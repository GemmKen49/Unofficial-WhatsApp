//! WhatsApp Classic engine: the ONLY place that touches upstream `whatsapp-rust`.
//!
//! Kotlin sees only the stable types below (`Engine`, `EngineEvent`,
//! `EngineListener`, `EngineError`). If upstream changes its API, fix
//! `run_bot` / `forward` here and nothing else.
//!
//! Written against whatsapp-rust 0.7.0 (verified against compiler errors and docs.rs).

uniffi::setup_scaffolding!();

use whatsapp_rust::features::{JoinGroupResult, MemberAddMode, MemberLinkMode, MemberShareHistoryMode, MembershipApprovalMode};
use std::path::PathBuf;
use std::sync::{Arc, Mutex, OnceLock};
use std::time::Duration;

use whatsapp_rust::bot::Bot;
use whatsapp_rust::features::{GroupDescription, GroupSubject, PollVoteCiphertext};
use whatsapp_rust::request::InfoQuery;
use whatsapp_rust::wacore_binary::builder::NodeBuilder;
use whatsapp_rust::wacore_binary::NodeContent;
use whatsapp_rust::download::{DownloadLimits, DownloadParams, MediaType};
use whatsapp_rust::media::{self, AudioOptions, DocumentOptions, ImageOptions, VideoOptions};
use whatsapp_rust::send::RevokeType;
use whatsapp_rust::types::presence::ReceiptType;
use whatsapp_rust::prelude::{wa, Jid, MessageBuilderExt, MessageExt};
use whatsapp_rust::pair_code::{CompanionWebClientType, PairCodeOptions};
use whatsapp_rust::store::SqliteStore;
use whatsapp_rust::types::events::{Event, LazyHistorySync};
use whatsapp_rust::{Client, TokioRuntime};
use whatsapp_rust::transport::TokioWebSocketTransportFactory;
use whatsapp_rust::http::UreqHttpClient;

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum EngineError {
    #[error("{0}")]
    Invalid(String),
    #[error("{0}")]
    Internal(String),
}

const MAX_UPLOAD_BYTES: u64 = 256 * 1024 * 1024;

/// Reference to a media attachment (incoming), also used to request its download.
/// `kind` is "image", "video", "document" or "viewonce" (never downloadable).
#[derive(Debug, Clone, uniffi::Record)]
pub struct MediaInfo {
    pub kind: String,
    pub mimetype: String,
    pub file_name: String,
    pub caption: String,
    pub file_length: u64,
    pub direct_path: String,
    pub media_key: Vec<u8>,
    pub file_sha256: Vec<u8>,
    pub file_enc_sha256: Vec<u8>,
    pub thumbnail: Vec<u8>,
    pub duration_secs: u32,
    /// Voice note (push-to-talk) rather than a plain audio file.
    pub voice: bool,
}

/// A local file to upload and send. `kind` is "image", "video", "audio" or "document".
#[derive(Debug, Clone, uniffi::Record)]
pub struct OutgoingMedia {
    pub chat_id: String,
    pub kind: String,
    pub path: String,
    pub mimetype: String,
    pub file_name: String,
    pub caption: String,
    pub thumbnail: Vec<u8>,
    pub duration_secs: u32,
    pub voice: bool,
    /// Send with the "Forwarded" label.
    pub forwarded: bool,
    /// Voice notes: loudness preview (64 values, 0..100). Empty = none.
    pub waveform: Vec<u8>,
    /// Set when forwarding a channel post.
    pub origin: Option<ChannelOrigin>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct ContactName {
    pub jid: String,
    pub name: String,
}

/// A community the account is part of (the parent group).
#[derive(Debug, Clone, uniffi::Record)]
pub struct CommunityInfo {
    pub jid: String,
    pub name: String,
}

/// A group linked to a community. `members` is 0 when the server did not report a count.
#[derive(Debug, Clone, uniffi::Record)]
pub struct CommunityGroupInfo {
    pub jid: String,
    pub name: String,
    pub announcement: bool,
    pub general: bool,
    pub members: u32,
}

/// A group both this account and a given person are in.
#[derive(Debug, Clone, uniffi::Record)]
pub struct CommonGroup {
    pub jid: String,
    pub name: String,
}

/// A channel (newsletter) the account follows.
#[derive(Debug, Clone, uniffi::Record)]
pub struct ChannelInfo {
    pub jid: String,
    pub name: String,
    pub description: String,
    pub subscribers: u64,
    pub verified: bool,
    /// Picture URL when the server sent one (empty otherwise).
    pub picture_url: String,
}

/// Where a forwarded message originally came from (a channel post), so WhatsApp shows the channel attribution.
#[derive(Debug, Clone, uniffi::Record)]
pub struct ChannelOrigin {
    pub jid: String,
    pub name: String,
    /// Server id of the post (0 = unknown, then the "view post" link is missing).
    pub server_id: u64,
}

/// A poll we just created: its message id and the secret needed to decrypt votes.
#[derive(Debug, Clone, uniffi::Record)]
pub struct PollCreated {
    pub message_id: String,
    pub secret: Vec<u8>,
}

/// One encrypted vote as it arrived.
#[derive(Debug, Clone, uniffi::Record)]
pub struct PollVoteInput {
    pub voter_id: String,
    pub enc_payload: Vec<u8>,
    pub enc_iv: Vec<u8>,
}

/// Voters of one poll option after decrypting all votes.
#[derive(Debug, Clone, uniffi::Record)]
pub struct PollTally {
    pub name: String,
    pub voters: Vec<String>,
}

/// How often one emoji was used on a channel post.
#[derive(Debug, Clone, uniffi::Record)]
pub struct ReactionCount {
    pub emoji: String,
    pub count: u64,
}

/// Reaction counts of one channel post.
#[derive(Debug, Clone, uniffi::Record)]
pub struct PostReactions {
    pub message_id: String,
    pub timestamp_secs: u64,
    /// The server's own id of the post (0 = unknown); channel reactions are addressed by it.
    pub server_id: u64,
    pub reactions: Vec<ReactionCount>,
    /// The post was deleted by the channel.
    pub deleted: bool,
}

/// One member of a group, as reported by the server.
#[derive(Debug, Clone, uniffi::Record)]
pub struct GroupMember {
    pub jid: String,
    /// Phone number JID when known (empty otherwise).
    pub phone: String,
    /// WhatsApp username when the member has one (empty otherwise).
    pub username: String,
    pub is_admin: bool,
    pub is_super_admin: bool,
}

/// Group info for the group screen.
#[derive(Debug, Clone, uniffi::Record)]
pub struct GroupDetails {
    pub id: String,
    pub subject: String,
    pub description: String,
    pub creation_secs: i64,
    pub announce: bool,
    pub locked: bool,
    pub members: Vec<GroupMember>,
    /// Any member may add people / share the invite link / share earlier messages with new members.
    pub members_add: bool,
    pub members_link: bool,
    pub members_history: bool,
    /// New members wait for an admin.
    pub approval: bool,
    /// Members may report messages to the admins.
    pub admin_reports: bool,
    /// Disappearing-message timer in seconds, 0 = off.
    pub ephemeral_secs: u32,
}

/// What an invite link points to, shown before joining or following.
#[derive(Debug, Clone, uniffi::Record)]
pub struct InviteInfo {
    pub jid: String,
    pub name: String,
    pub members: u64,
}

/// A profile picture on the WhatsApp CDN: `id` changes whenever the picture changes, `url` is fetched by the app.
#[derive(Debug, Clone, uniffi::Record)]
pub struct PictureRef {
    pub id: String,
    pub url: String,
}

/// One server-side privacy setting, as wire names (`last`, `profile`, `status`, `groupadd`, ...) and values (`all`, `contacts`, ...).
#[derive(Debug, Clone, uniffi::Record)]
pub struct PrivacyEntry {
    pub category: String,
    pub value: String,
}

/// Public profile of a WhatsApp Business account (empty strings / lists when a field is not set).
#[derive(Debug, Clone, uniffi::Record)]
pub struct BusinessInfo {
    pub description: String,
    pub email: String,
    pub address: String,
    pub websites: Vec<String>,
    pub categories: Vec<String>,
    /// "day|mode|open|close" per configured day (day mon..sun, minutes since midnight).
    pub hours: Vec<String>,
    pub timezone: String,
}

/// One decoded-ready H.264 Annex-B access unit received from the peer.
#[derive(Debug, Clone, uniffi::Record)]
pub struct CallVideoFrame {
    pub data: Vec<u8>,
    pub keyframe: bool,
}

/// A status update to post: `kind` is "text", "image" or "video".
#[derive(Debug, Clone, uniffi::Record)]
pub struct OutgoingStatus {
    pub kind: String,
    pub text: String,
    pub path: String,
    pub mimetype: String,
    pub caption: String,
    pub thumbnail: Vec<u8>,
    pub duration_secs: u32,
    pub background_argb: u32,
    /// Contacts (phone-number ids) who receive it.
    pub recipients: Vec<String>,
}

/// Stable, protocol-agnostic events for the Android side.
#[derive(Debug, Clone, uniffi::Enum)]
pub enum EngineEvent {
    /// A call is ringing. `group_jid` is empty for a 1:1 call.
    CallIncoming { call_id: String, from: String, is_video: bool, group_jid: String, username: String },
    /// A call ended (hung up, rejected, timed out or dropped); also fires when the caller gives up while ringing.
    CallEnded { call_id: String, reason: String },
    /// The peer turned its video on or off during a call.
    CallPeerVideo { call_id: String, enabled: bool },
    /// Latest raw call event from the engine (diagnostics shown on the call screen).
    CallStatus { call_id: String, text: String },
    PairingCode { code: String, timeout_secs: u64 },
    PairingQr { code: String },
    Paired,
    PairFailed { reason: String },
    Connected,
    Disconnected,
    LoggedOut,
    Fatal { reason: String },
    /// A text message (incoming, or sent from another device of this account).
    MessageReceived {
        chat_id: String,
        sender_id: String,
        message_id: String,
        text: String,
        timestamp_ms: i64,
        from_me: bool,
        is_group: bool,
        push_name: String,
        media: Option<MediaInfo>,
        /// Set when this message quotes another one (text replies only).
        reply_to_id: String,
        reply_to_sender: String,
        reply_to_text: String,
        /// The message carries WhatsApp's "Forwarded" label.
        forwarded: bool,
        /// Ids (jids) mentioned with @ in the message.
        mentions: Vec<String>,
        /// A status that somebody reshared (WhatsApp's status attribution says "reshared").
        reshared: bool,
        /// Chat the quoted message belongs to ("status@broadcast" when replying to a status).
        reply_to_chat: String,
        /// Id of the album (stacked photos / videos) this message belongs to, empty when it is not part of one.
        album_parent_id: String,
        /// Background colour (ARGB) of a text status, 0 when none.
        background_argb: u32,
        /// The message mentions everybody ("@all": a mention that is not tied to one id).
        mentions_all: bool,
        /// True for messages replayed by history sync (no notification / receipts).
        historical: bool,
    },
    /// The sender (or one of our other devices) deleted a message for everyone.
    MessageRevoked { chat_id: String, message_id: String },
    /// The sender edited one of their messages.
    MessageEdited { chat_id: String, message_id: String, new_text: String },
    /// A reaction was added (or removed, `emoji` empty) on a message.
    ReactionReceived {
        chat_id: String,
        message_id: String,
        sender_id: String,
        emoji: String,
        from_me: bool,
    },
    /// Link preview data that came with a text message.
    LinkPreview {
        chat_id: String,
        message_id: String,
        url: String,
        title: String,
        description: String,
    },
    /// Options, answer limit and secret of a poll message.
    PollInfo { chat_id: String, message_id: String, options: Vec<String>, selectable: u32, secret: Vec<u8>, hide_names: bool, end_time_ms: i64 },
    /// A message was pinned or unpinned in a chat (`duration_secs` is how long a pin lasts, 0 when unpinning).
    MessagePinned { chat_id: String, target_id: String, pin: bool, duration_secs: u32, by: String },
    /// An encrypted vote on a poll.
    PollVote { chat_id: String, poll_id: String, voter_id: String, enc_payload: Vec<u8>, enc_iv: Vec<u8>, timestamp_ms: i64 },
    /// Server-side id of a channel post (reactions pushed by the server refer to it).
    ServerId { chat_id: String, message_id: String, server_id: u64 },
    /// Reaction counts pushed by the server for channel posts (`message_id` of each entry is the server id).
    LiveReactions { chat_id: String, posts: Vec<PostReactions> },
    /// Someone started or stopped typing / recording; `state` is "composing", "recording" or "paused".
    Typing { chat_id: String, sender_id: String, state: String },
    /// A chat name learned from history sync.
    ChatInfo { chat_id: String, name: String },
    /// Contact push names learned from history sync.
    ContactNames { names: Vec<ContactName> },
    /// "delivered" or "read" receipt from a recipient for messages we sent.
    ReceiptReceived {
        chat_id: String,
        message_ids: Vec<String>,
        kind: String,
        /// Who sent the receipt (a group member in groups; the chat itself in 1:1 chats).
        participant: String,
    },
}

#[uniffi::export(with_foreign)]
pub trait EngineListener: Send + Sync {
    fn on_event(&self, event: EngineEvent);
}

fn runtime() -> &'static tokio::runtime::Runtime {
    static RT: OnceLock<tokio::runtime::Runtime> = OnceLock::new();
    RT.get_or_init(|| {
        tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .build()
            .expect("failed to build tokio runtime")
    })
}

/// Full error text including the underlying causes (e.g. "IQ request failed: <server rejection>"), without
/// repeating a cause that the outer message already contains.
/// Builds a value of a `#[non_exhaustive]` type: struct literals are not allowed on those since 0.8.0.
fn mk<T: Default>(f: impl FnOnce(&mut T)) -> T {
    let mut v = T::default();
    f(&mut v);
    v
}

fn error_chain(e: &(dyn std::error::Error + 'static)) -> String {
    let mut out = e.to_string();
    let mut cur = e.source();
    while let Some(s) = cur {
        let m = s.to_string();
        if !m.is_empty() && !out.contains(&m) {
            out.push_str(": ");
            out.push_str(&m);
        }
        cur = s.source();
    }
    out
}

/// Reads one entry of the subscribed-newsletters response (same layout the official client parses).
fn parse_channel(v: &serde_json::Value) -> Option<ChannelInfo> {
    let jid = v.get("id")?.as_str()?.to_string();
    let meta = v.get("thread_metadata");
    let text = |key: &str| -> String {
        meta.and_then(|m| m.get(key))
            .and_then(|x| x.get("text").and_then(|t| t.as_str()).or_else(|| x.as_str()))
            .unwrap_or("")
            .to_string()
    };
    let subscribers = meta
        .and_then(|m| m.get("subscribers_count"))
        .and_then(|x| x.as_u64().or_else(|| x.as_str().and_then(|t| t.parse().ok())))
        .unwrap_or(0);
    let verified = meta
        .and_then(|m| m.get("verification"))
        .and_then(|x| x.as_str())
        .map(|t| t.eq_ignore_ascii_case("verified"))
        .unwrap_or(false);
    let pic = |key: &str| -> String {
        meta.and_then(|m| m.get(key))
            .and_then(|p| {
                p.get("direct_path")
                    .and_then(|d| d.as_str())
                    .filter(|d| d.starts_with('/'))
                    .map(|d| format!("https://mmg.whatsapp.net{d}"))
                    .or_else(|| p.get("url").and_then(|u| u.as_str()).map(str::to_string))
            })
            .unwrap_or_default()
    };
    let picture_url = Some(pic("preview")).filter(|u| !u.is_empty()).unwrap_or_else(|| pic("picture"));
    Some(ChannelInfo { jid, name: text("name"), description: text("description"), subscribers, verified, picture_url })
}

/// ContextInfo that makes WhatsApp show the "Forwarded" label.
fn forward_context(origin: Option<&ChannelOrigin>) -> wa::ContextInfo {
    let mut ci = mk(|v: &mut wa::ContextInfo| { v.is_forwarded = Some(true); v.forwarding_score = Some(1); });
    if let Some(o) = origin {
        ci.forwarded_newsletter_message_info = whatsapp_rust::protobuf::MessageField::some(mk(|v: &mut wa::context_info::ForwardedNewsletterMessageInfo| { v.newsletter_jid = Some(o.jid.clone()); v.server_message_id = if o.server_id > 0 { Some(o.server_id as i32) } else { None }; v.newsletter_name = non_empty(o.name.clone()); }));
    }
    ci
}

type ClientSlot = Arc<Mutex<Option<Arc<Client>>>>;

#[derive(uniffi::Object)]
pub struct Engine {
    data_dir: PathBuf,
    listener: Arc<dyn EngineListener>,
    task: Mutex<Option<tokio::task::JoinHandle<()>>>,
    client: ClientSlot,
}

#[uniffi::export]
impl Engine {
    #[uniffi::constructor]
    pub fn new(data_dir: String, listener: Arc<dyn EngineListener>) -> Arc<Self> {
        // Warn level only: upstream logs phone numbers and pair codes at info.
        android_logger::init_once(
            android_logger::Config::default()
                .with_max_level(log::LevelFilter::Warn)
                .with_tag("WAClassic"),
        );
        let _ = std::fs::create_dir_all(&data_dir);
        Arc::new(Self {
            data_dir: PathBuf::from(data_dir),
            listener,
            task: Mutex::new(None),
            client: Arc::new(Mutex::new(None)),
        })
    }

    /// Start (or resume) the connection. With `pairing_phone` set (digits,
    /// country code first, no leading zero) a pairing code is requested; it
    /// arrives as `EngineEvent::PairingCode`. With `None`, an existing
    /// session is resumed.
    pub fn start(&self, pairing_phone: Option<String>) -> Result<(), EngineError> {
        let phone = pairing_phone
            .map(|p| p.chars().filter(|c| c.is_ascii_digit()).collect::<String>());
        if let Some(p) = &phone {
            if p.len() < 8 || p.len() > 15 || p.starts_with('0') {
                return Err(EngineError::Invalid("Invalid phone number".into()));
            }
        }
        let mut guard = self
            .task
            .lock()
            .map_err(|e| EngineError::Internal(e.to_string()))?;
        if guard.as_ref().is_some_and(|h| !h.is_finished()) {
            return Ok(());
        }
        let db = self.data_dir.join("whatsapp.db");
        let listener = self.listener.clone();
        let slot = self.client.clone();
        *guard = Some(runtime().spawn(async move {
            if let Err(e) = run_bot(db, phone, listener.clone(), slot).await {
                listener.on_event(EngineEvent::Fatal { reason: e.to_string() });
            }
        }));
        Ok(())
    }

    /// Graceful disconnect, then abort the task if it has not ended on its own.
    pub fn stop(&self) {
        let client = self.client.lock().ok().and_then(|mut g| g.take());
        let task = self.task.lock().ok().and_then(|mut g| g.take());
        if client.is_none() && task.is_none() {
            return;
        }
        runtime().spawn(async move {
            // 0.8.0 removed `Client::disconnect`; dropping our handle and aborting the task below ends the session.
            drop(client);
            tokio::time::sleep(Duration::from_millis(300)).await;
            if let Some(t) = task {
                t.abort();
            }
        });
    }

    pub fn is_running(&self) -> bool {
        self.task
            .lock()
            .map(|g| g.as_ref().is_some_and(|h| !h.is_finished()))
            .unwrap_or(false)
    }

    /// Send a text message to `chat_jid`. Blocks until the server accepts it (30 s timeout).
    /// Call from a background thread. Returns the message id.
    pub fn send_text(&self, chat_jid: String, text: String) -> Result<String, EngineError> {
        let jid: Jid = chat_jid
            .parse()
            .map_err(|e| EngineError::Invalid(format!("Invalid chat id: {e}")))?;
        let client = self
            .client
            .lock()
            .ok()
            .and_then(|g| g.clone())
            .ok_or_else(|| EngineError::Internal("Not connected".into()))?;
        runtime().block_on(async move {
            tokio::time::timeout(
                Duration::from_secs(30),
                client.send_message(&jid, wa::Message::text(text.as_str())),
            )
            .await
            .map_err(|_| EngineError::Internal("Send timed out".into()))?
            .map(|sent| sent.message_id.to_string())
            .map_err(|e| EngineError::Internal(e.to_string()))
        })
    }

    /// Sends text that @mentions people (their ids go into the context info; the text carries "@<number>" for each).
    /// A non-empty `reply_to_id` quotes that message like [`send_reply`].
    pub fn send_text_mentioning(
        &self,
        chat_jid: String,
        text: String,
        mentioned: Vec<String>,
        mention_all: bool,
        reply_to_id: String,
        reply_to_sender: String,
        reply_to_text: String,
    ) -> Result<String, EngineError> {
        let jid = parse_jid(&chat_jid)?;
        let client = self.connected_client()?;
        let context = mk(|v: &mut wa::ContextInfo| {
            v.mentioned_jid = mentioned;
            if mention_all {
                // WhatsApp's own "@all": a mention that is not tied to one id (the ids above make sure everyone is notified).
                v.non_jid_mentions = Some(1);
            }
            if !reply_to_id.is_empty() {
                v.stanza_id = Some(reply_to_id);
                v.participant = non_empty(reply_to_sender);
                v.quoted_message = whatsapp_rust::protobuf::MessageField::some(wa::Message::text(reply_to_text.as_str()));
            }
        });
        let msg = mk(|v: &mut wa::Message| {
            v.extended_text_message = whatsapp_rust::protobuf::MessageField::some(mk(|v: &mut wa::message::ExtendedTextMessage| {
                v.text = Some(text);
                v.context_info = whatsapp_rust::protobuf::MessageField::some(context);
            }));
        });
        runtime().block_on(async move {
            tokio::time::timeout(Duration::from_secs(30), client.send_message(&jid, msg))
                .await
                .map_err(|_| EngineError::Internal("Send timed out".into()))?
                .map(|sent| sent.message_id.to_string())
                .map_err(|e| EngineError::Internal(e.to_string()))
        })
    }

    /// Pins (`duration_secs` > 0, WhatsApp offers 24 h / 7 d / 30 d) or unpins (`pin` false) a message for everyone.
    pub fn pin_message(
        &self,
        chat_jid: String,
        target_id: String,
        target_from_me: bool,
        target_sender: String,
        pin: bool,
        duration_secs: u32,
    ) -> Result<(), EngineError> {
        let jid = parse_jid(&chat_jid)?;
        let client = self.connected_client()?;
        let key = mk(|k: &mut wa::MessageKey| {
            k.remote_jid = Some(chat_jid.clone());
            k.from_me = Some(target_from_me);
            k.id = Some(target_id);
            k.participant = non_empty(target_sender);
        });
        let pin_msg = mk(|p: &mut wa::message::PinInChatMessage| {
            p.key = whatsapp_rust::protobuf::MessageField::some(key);
            p.r#type = Some(if pin {
                wa::message::pin_in_chat_message::Type::PIN_FOR_ALL
            } else {
                wa::message::pin_in_chat_message::Type::UNPIN_FOR_ALL
            });
            p.sender_timestamp_ms = Some(std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0));
        });
        let msg = mk(|v: &mut wa::Message| {
            v.pin_in_chat_message = whatsapp_rust::protobuf::MessageField::some(pin_msg);
            if pin {
                v.message_context_info = whatsapp_rust::protobuf::MessageField::some(mk(|c: &mut wa::MessageContextInfo| {
                    c.message_add_on_duration_in_secs = Some(duration_secs);
                }));
            }
        });
        runtime().block_on(async move {
            tokio::time::timeout(Duration::from_secs(30), client.send_message(&jid, msg))
                .await
                .map_err(|_| EngineError::Internal("Send timed out".into()))?
                .map(|_| ())
                .map_err(|e| EngineError::Internal(e.to_string()))
        })
    }

    /// Send a text message with the "Forwarded" label.
    pub fn forward_text(&self, chat_jid: String, text: String, origin: Option<ChannelOrigin>) -> Result<String, EngineError> {
        let jid: Jid = chat_jid
            .parse()
            .map_err(|e| EngineError::Invalid(format!("Invalid chat id: {e}")))?;
        let client = self.connected_client()?;
        let msg = mk(|v: &mut wa::Message| { v.extended_text_message = whatsapp_rust::protobuf::MessageField::some(mk(|v: &mut wa::message::ExtendedTextMessage| { v.text = Some(text); v.context_info = whatsapp_rust::protobuf::MessageField::some(forward_context(origin.as_ref())); })); });
        runtime().block_on(async move {
            tokio::time::timeout(Duration::from_secs(30), client.send_message(&jid, msg))
                .await
                .map_err(|_| EngineError::Internal("Send timed out".into()))?
                .map(|sent| sent.message_id.to_string())
                .map_err(|e| EngineError::Internal(e.to_string()))
        })
    }

    /// Send a text message that quotes another message.
    /// `reply_to_sender` is the quoted author (empty for our own messages / 1:1 chats).
    pub fn send_reply(
        &self,
        chat_jid: String,
        text: String,
        reply_to_id: String,
        reply_to_sender: String,
        reply_to_text: String,
        reply_to_chat: String,
    ) -> Result<String, EngineError> {
        let jid: Jid = chat_jid
            .parse()
            .map_err(|e| EngineError::Invalid(format!("Invalid chat id: {e}")))?;
        let client = self.connected_client()?;
        let context = mk(|v: &mut wa::ContextInfo| { v.stanza_id = Some(reply_to_id); v.participant = if reply_to_sender.is_empty() { None } else { Some(reply_to_sender) }; v.quoted_message = whatsapp_rust::protobuf::MessageField::some(wa::Message::text(reply_to_text.as_str())); // Set to status@broadcast when replying to a status update.
            v.remote_jid = non_empty(reply_to_chat); });
        let msg = mk(|v: &mut wa::Message| { v.extended_text_message = whatsapp_rust::protobuf::MessageField::some(mk(|v: &mut wa::message::ExtendedTextMessage| { v.text = Some(text); v.context_info = whatsapp_rust::protobuf::MessageField::some(context); })); });
        runtime().block_on(async move {
            tokio::time::timeout(Duration::from_secs(30), client.send_message(&jid, msg))
                .await
                .map_err(|_| EngineError::Internal("Send timed out".into()))?
                .map(|sent| sent.message_id.to_string())
                .map_err(|e| EngineError::Internal(e.to_string()))
        })
    }

    /// Send a text message with link preview data (title/description of `url`).
    pub fn send_text_with_preview(
        &self,
        chat_jid: String,
        text: String,
        url: String,
        title: String,
        description: String,
    ) -> Result<String, EngineError> {
        let jid = parse_jid(&chat_jid)?;
        let client = self.connected_client()?;
        let msg = mk(|v: &mut wa::Message| { v.extended_text_message = whatsapp_rust::protobuf::MessageField::some(mk(|v: &mut wa::message::ExtendedTextMessage| { v.text = Some(text); v.matched_text = Some(url); v.title = non_empty(title); v.description = non_empty(description); })); });
        runtime().block_on(async move {
            tokio::time::timeout(Duration::from_secs(30), client.send_message(&jid, msg))
                .await
                .map_err(|_| EngineError::Internal("Send timed out".into()))?
                .map(|sent| sent.message_id.to_string())
                .map_err(|e| EngineError::Internal(e.to_string()))
        })
    }

    /// Edit the text of one of our own messages.
    pub fn edit_message(&self, chat_jid: String, message_id: String, new_text: String) -> Result<(), EngineError> {
        let jid = parse_jid(&chat_jid)?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            tokio::time::timeout(
                Duration::from_secs(30),
                client.edit_message_raw(jid, message_id, wa::Message::text(new_text.as_str()), Default::default()),
            )
            .await
            .map_err(|_| EngineError::Internal("Edit timed out".into()))?
            .map(|_| ())
            .map_err(|e| EngineError::Internal(e.to_string()))
        })
    }

    /// React to a message; an empty `emoji` removes our reaction. `target_sender` is the original author in groups.
    pub fn send_reaction(
        &self,
        chat_jid: String,
        message_id: String,
        target_sender: String,
        target_from_me: bool,
        emoji: String,
    ) -> Result<(), EngineError> {
        let jid = parse_jid(&chat_jid)?;
        let client = self.connected_client()?;
        let key = mk(|v: &mut wa::MessageKey| {
            v.remote_jid = Some(chat_jid);
            v.from_me = Some(target_from_me);
            v.id = Some(message_id);
            v.participant = if target_from_me { None } else { non_empty(target_sender) };
        });
        runtime().block_on(async move {
            tokio::time::timeout(Duration::from_secs(30), client.send_reaction_raw(jid, key, &emoji))
                .await
                .map_err(|_| EngineError::Internal("Reaction timed out".into()))?
                .map(|_| ())
                .map_err(|e| EngineError::Internal(e.to_string()))
        })
    }

    /// Tell the chat that we are typing ("composing"), recording ("recording") or stopped ("paused").
    pub fn send_typing(&self, chat_jid: String, state: String) -> Result<(), EngineError> {
        let jid = parse_jid(&chat_jid)?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            let cs = client.chatstate();
            let r = match state.as_str() {
                "composing" => cs.send_composing(&jid).await,
                "recording" => cs.send_recording(&jid).await,
                _ => cs.send_paused(&jid).await,
            };
            r.map_err(|e| EngineError::Internal(e.to_string()))
        })
    }

    /// React to a channel post (empty `emoji` removes our reaction). The post is looked up in the latest 50 posts by
    /// message id, then by time, because the server addresses reactions by its own post id.
    pub fn channel_react(&self, channel_jid: String, message_id: String, timestamp_secs: i64, emoji: String) -> Result<(), EngineError> {
        let jid = parse_jid(&channel_jid)?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            // The server addresses a reaction by its own post id, so find the post first.
            let posts = channel_history(&client, &jid, 50, 25).await?;
            let post = posts
                .iter()
                .find(|p| p.message_id == message_id)
                .or_else(|| posts.iter().find(|p| p.timestamp as i64 == timestamp_secs))
                .ok_or_else(|| EngineError::Invalid("That post is not among the latest channel posts".into()))?;
            // 0.8.0: reactions take a typed reference with the server content id (a client id is optional).
            let content_id = whatsapp_rust::MessageId::new(post.message_id.as_str()).ok();
            let target = whatsapp_rust::NewsletterMessageRef::new(
                &jid,
                content_id,
                Some(whatsapp_rust::ServerMessageId::new(post.server_id)),
            )
            .map_err(|e| EngineError::Invalid(e.to_string()))?;
            tokio::time::timeout(Duration::from_secs(30), client.newsletter().send_reaction(&target, &emoji))
                .await
                .map_err(|_| EngineError::Internal("Request timed out".into()))?
                .map(|_| ())
                .map_err(|e| EngineError::Internal(error_chain(&e)))
        })
    }

    /// Server id of a channel post (0 when it is not among the latest 30), used to attribute forwarded posts.
    pub fn channel_post_server_id(&self, channel_jid: String, message_id: String, timestamp_secs: i64) -> Result<u64, EngineError> {
        let jid = parse_jid(&channel_jid)?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            let posts = channel_history(&client, &jid, 30, 25).await?;
            Ok(posts
                .iter()
                .find(|p| p.message_id == message_id)
                .or_else(|| posts.iter().find(|p| p.timestamp as i64 == timestamp_secs))
                .map(|p| p.server_id)
                .unwrap_or(0))
        })
    }

    /// Asks the server to push reaction counts of a channel for a while; returns for how many seconds.
    pub fn subscribe_channel_live(&self, channel_jid: String) -> Result<u64, EngineError> {
        let jid = parse_jid(&channel_jid)?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            tokio::time::timeout(Duration::from_secs(25), client.newsletter().subscribe_live_updates(jid))
                .await
                .map_err(|_| EngineError::Internal("Request timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))
        })
    }

    /// Creates a poll in a chat (2..=12 options, `selectable` = how many answers one person may pick).
    pub fn create_poll(&self, chat_jid: String, question: String, options: Vec<String>, selectable: u32) -> Result<PollCreated, EngineError> {
        let jid = parse_jid(&chat_jid)?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            let created = tokio::time::timeout(
                Duration::from_secs(30),
                client.polls().create(jid, &question, &options, selectable),
            )
            .await
            .map_err(|_| EngineError::Internal("Send timed out".into()))?
            .map_err(|e| EngineError::Invalid(e.to_string()))?;
            // 0.8.0 port: `into_parts()` is documented; `MessageSecret::as_bytes()` is a guess.
            let (sent, _creator, secret) = created.into_parts();
            Ok(PollCreated { message_id: sent.message_id.to_string(), secret: secret.as_bytes().to_vec() })
        })
    }

    /// Votes on a poll (an empty `options` list clears our vote).
    pub fn vote_poll(
        &self,
        chat_jid: String,
        poll_id: String,
        creator_jid: String,
        secret: Vec<u8>,
        options: Vec<String>,
    ) -> Result<(), EngineError> {
        let chat = parse_jid(&chat_jid)?;
        let creator = parse_jid(&creator_jid)?;
        let client = self.connected_client()?;
        // 0.8.0: `vote_raw` takes explicit addressing and the stored secret (the app keeps no PollRef).
        runtime().block_on(async move {
            tokio::time::timeout(Duration::from_secs(30), client.polls().vote_raw(chat, &poll_id, &creator, &secret, &options))
                .await
                .map_err(|_| EngineError::Internal("Request timed out".into()))?
                .map(|_| ())
                .map_err(|e| EngineError::Internal(error_chain(&e)))
        })
    }

    /// Decrypts all collected votes of a poll and returns the voters per option (same order as `options`).
    pub fn tally_poll(
        &self,
        poll_id: String,
        creator_jid: String,
        secret: Vec<u8>,
        options: Vec<String>,
        votes: Vec<PollVoteInput>,
    ) -> Result<Vec<PollTally>, EngineError> {
        let creator = parse_jid(&creator_jid)?;
        let client = self.connected_client()?;
        let parsed: Vec<(Jid, Vec<u8>, Vec<u8>)> = votes
            .into_iter()
            .filter_map(|v| v.voter_id.parse::<Jid>().ok().map(|j| (j, v.enc_payload, v.enc_iv)))
            .collect();
        runtime().block_on(async move {
            let refs: Vec<(&Jid, PollVoteCiphertext<'_>)> = parsed
                .iter()
                .map(|(j, p, i)| (j, PollVoteCiphertext { enc_payload: p.as_slice(), enc_iv: i.as_slice() }))
                .collect();
            let res = client
                .polls()
                .aggregate_votes(&options, &refs, &secret, &poll_id, &creator)
                .await
                .map_err(|e| EngineError::Internal(e.to_string()))?;
            Ok(res.into_iter().map(|r| PollTally { name: r.name, voters: r.voters }).collect())
        })
    }

    /// Reaction counts of the latest `count` posts of a channel.
    pub fn channel_reactions(&self, channel_jid: String, count: u32) -> Result<Vec<PostReactions>, EngineError> {
        let jid = parse_jid(&channel_jid)?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            let posts = channel_history(&client, &jid, count, 45).await?;
            Ok(posts
                .into_iter()
                .map(|p| PostReactions {
                    message_id: p.message_id,
                    timestamp_secs: p.timestamp,
                    server_id: p.server_id,
                    reactions: p.reactions,
                    deleted: p.deleted,
                })
                .collect())
        })
    }

    /// Full group info (subject, description, flags, members with admin roles, numbers and usernames).
    pub fn group_details(&self, group_jid: String) -> Result<GroupDetails, EngineError> {
        let jid = parse_jid(&group_jid)?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            let m = tokio::time::timeout(Duration::from_secs(20), client.groups().fetch_metadata(&jid))
                .await
                .map_err(|_| EngineError::Internal("Group lookup timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))?;
            Ok(GroupDetails {
                id: m.id.to_string(),
                subject: m.subject.clone().unwrap_or_default(),
                description: m.description.clone().unwrap_or_default(),
                creation_secs: m.creation_time.map(|t| t as i64).unwrap_or(0),
                announce: m.is_announcement,
                locked: m.is_locked,
                members_add: m.member_add_mode == Some(MemberAddMode::AllMemberAdd),
                members_link: m.member_link_mode == Some(MemberLinkMode::AllMemberLink),
                members_history: m.member_share_history_mode == Some(MemberShareHistoryMode::AllMemberShare),
                approval: m.membership_approval,
                admin_reports: m.allow_admin_reports,
                ephemeral_secs: m.ephemeral.as_ref().and_then(|e| e.expiration).unwrap_or(0),
                members: m
                    .participants
                    .iter()
                    .map(|p| GroupMember {
                        jid: p.jid.to_string(),
                        phone: p.phone_number.as_ref().map(|j| j.to_string()).unwrap_or_default(),
                        username: p.username.as_ref().map(|u| u.to_string()).unwrap_or_default(),
                        is_admin: p.is_admin(),
                        is_super_admin: p.is_super_admin(),
                    })
                    .collect(),
            })
        })
    }

    pub fn group_set_subject(&self, group_jid: String, subject: String) -> Result<(), EngineError> {
        let jid = parse_jid(&group_jid)?;
        let subject = GroupSubject::new(subject).map_err(|e| EngineError::Invalid(e.to_string()))?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            tokio::time::timeout(Duration::from_secs(20), client.groups().set_subject(jid, subject))
                .await
                .map_err(|_| EngineError::Internal("Request timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))
        })
    }

    /// Set the group description; an empty text deletes it.
    pub fn group_set_description(&self, group_jid: String, description: String) -> Result<(), EngineError> {
        let jid = parse_jid(&group_jid)?;
        let desc = if description.trim().is_empty() {
            None
        } else {
            Some(GroupDescription::new(description).map_err(|e| EngineError::Invalid(e.to_string()))?)
        };
        let client = self.connected_client()?;
        runtime().block_on(async move {
            tokio::time::timeout(
                Duration::from_secs(20),
                client.groups().set_description(jid, desc, Default::default()),
            )
            .await
            .map_err(|_| EngineError::Internal("Request timed out".into()))?
            .map_err(|e| EngineError::Internal(error_chain(&e)))
        })
    }

    /// `action` is "add", "remove", "promote" or "demote". Returns the ids the server refused.
    pub fn group_change_members(
        &self,
        group_jid: String,
        action: String,
        members: Vec<String>,
    ) -> Result<Vec<String>, EngineError> {
        let jid = parse_jid(&group_jid)?;
        let list: Vec<Jid> = members.iter().map(|m| parse_jid(m)).collect::<Result<_, _>>()?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            let groups = client.groups();
            let fut = async {
                let r = match action.as_str() {
                    "add" => groups.add_participants(jid.clone(), &list).await,
                    "remove" => groups.remove_participants(jid.clone(), &list).await,
                    "promote" => groups.promote_participants(jid.clone(), &list).await,
                    "demote" => groups.demote_participants(jid.clone(), &list).await,
                    other => return Err(EngineError::Invalid(format!("Unknown action {other}"))),
                };
                r.map_err(|e| EngineError::Internal(error_chain(&e)))
            };
            let res = tokio::time::timeout(Duration::from_secs(30), fut)
                .await
                .map_err(|_| EngineError::Internal("Request timed out".into()))??;
            Ok(res.iter().filter(|r| !r.is_ok()).map(|r| r.jid.to_string()).collect())
        })
    }

    pub fn group_leave(&self, group_jid: String) -> Result<(), EngineError> {
        let jid = parse_jid(&group_jid)?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            tokio::time::timeout(Duration::from_secs(20), client.groups().leave(jid))
                .await
                .map_err(|_| EngineError::Internal("Request timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))
        })
    }

    pub fn group_invite_link(&self, group_jid: String, reset: bool) -> Result<String, EngineError> {
        let jid = parse_jid(&group_jid)?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            let code = tokio::time::timeout(Duration::from_secs(20), client.groups().get_invite_link(jid, reset))
                .await
                .map_err(|_| EngineError::Internal("Request timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))?;
            Ok(if code.starts_with("http") { code } else { format!("https://chat.whatsapp.com/{code}") })
        })
    }

    /// Only admins can send messages / only admins can edit group info.
    pub fn group_set_restrictions(&self, group_jid: String, announce: bool, locked: bool) -> Result<(), EngineError> {
        let jid = parse_jid(&group_jid)?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            let g = client.groups();
            let fut = async {
                g.set_announce(jid.clone(), announce).await?;
                g.set_locked(jid.clone(), locked).await
            };
            tokio::time::timeout(Duration::from_secs(30), fut)
                .await
                .map_err(|_| EngineError::Internal("Request timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))
        })
    }

    /// One group permission. `value` is 0 / 1, except for "ephemeral" (seconds).
    pub fn group_set_permission(&self, group_jid: String, key: String, value: u32) -> Result<(), EngineError> {
        let jid = parse_jid(&group_jid)?;
        let client = self.connected_client()?;
        let on = value != 0;
        runtime().block_on(async move {
            let fut = async {
                let g = client.groups();
                match key.as_str() {
                    "announce" => g.set_announce(jid.clone(), on).await,
                    "locked" => g.set_locked(jid.clone(), on).await,
                    "members_add" => {
                        let mode = if on { MemberAddMode::AllMemberAdd } else { MemberAddMode::AdminAdd };
                        g.set_member_add_mode(jid.clone(), mode).await
                    }
                    "members_link" => {
                        let mode = if on { MemberLinkMode::AllMemberLink } else { MemberLinkMode::AdminLink };
                        g.set_member_link_mode(&jid, mode).await
                    }
                    "members_history" => {
                        let mode = if on { MemberShareHistoryMode::AllMemberShare } else { MemberShareHistoryMode::AdminShare };
                        g.set_member_share_history_mode(&jid, mode).await
                    }
                    "approval" => {
                        let mode = if on { MembershipApprovalMode::On } else { MembershipApprovalMode::Off };
                        g.set_membership_approval(jid.clone(), mode).await
                    }
                    "admin_reports" => g.set_allow_admin_reports(jid.clone(), on).await,
                    _ => g.set_ephemeral(jid.clone(), value).await,
                }
            };
            tokio::time::timeout(Duration::from_secs(30), fut)
                .await
                .map_err(|_| EngineError::Internal("Request timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))
        })
    }

    /// Looks up a group (chat.whatsapp.com) or channel (whatsapp.com/channel) invite code.
    pub fn invite_info(&self, code: String, channel: bool) -> Result<InviteInfo, EngineError> {
        let client = self.connected_client()?;
        runtime().block_on(async move {
            let lookup = async {
                if channel {
                    let m = client.newsletter().get_metadata_by_invite(&code).await.map_err(|e| error_chain(&e))?;
                    Ok::<_, String>(InviteInfo { jid: m.jid.to_string(), name: m.name.clone(), members: m.subscriber_count })
                } else {
                    let m = client.groups().get_invite_info(&code).await.map_err(|e| error_chain(&e))?;
                    Ok(InviteInfo {
                        jid: m.id.to_string(),
                        name: m.subject.clone().unwrap_or_default(),
                        members: m.participants.len() as u64,
                    })
                }
            };
            tokio::time::timeout(Duration::from_secs(20), lookup)
                .await
                .map_err(|_| EngineError::Internal("Invite lookup timed out".into()))?
                .map_err(EngineError::Internal)
        })
    }

    /// Joins the group / follows the channel. False: a group admin still has to approve the request.
    pub fn accept_invite(&self, code: String, jid: String, channel: bool) -> Result<bool, EngineError> {
        let target = parse_jid(&jid)?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            let join = async {
                if channel {
                    client.newsletter().join(&target).await.map(|_| true).map_err(|e| error_chain(&e))
                } else {
                    client
                        .groups()
                        .join_with_invite_code(&code)
                        .await
                        .map(|r| matches!(r, JoinGroupResult::Joined(_)))
                        .map_err(|e| error_chain(&e))
                }
            };
            tokio::time::timeout(Duration::from_secs(30), join)
                .await
                .map_err(|_| EngineError::Internal("Joining timed out".into()))?
                .map_err(EngineError::Internal)
        })
    }

    /// Delete one of our own messages for everyone in the chat.
    pub fn revoke_message(&self, chat_jid: String, message_id: String) -> Result<(), EngineError> {
        let jid: Jid = chat_jid
            .parse()
            .map_err(|e| EngineError::Invalid(format!("Invalid chat id: {e}")))?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            tokio::time::timeout(
                Duration::from_secs(30),
                client.revoke_message_raw(jid, message_id, RevokeType::Sender),
            )
            .await
            .map_err(|_| EngineError::Internal("Delete timed out".into()))?
            .map(|_| ())
            .map_err(|e| EngineError::Internal(e.to_string()))
        })
    }

    /// Current subject (name) of a group.
    pub fn group_subject(&self, group_jid: String) -> Result<String, EngineError> {
        let jid: Jid = group_jid
            .parse()
            .map_err(|e| EngineError::Invalid(format!("Invalid group id: {e}")))?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            tokio::time::timeout(Duration::from_secs(20), client.groups().fetch_metadata(&jid))
                .await
                .map_err(|_| EngineError::Internal("Group lookup timed out".into()))?
                .map(|m| m.subject.unwrap_or_default())
                .map_err(|e| EngineError::Internal(e.to_string()))
        })
    }

    /// The account's own phone-number JID (e.g. `491701234567:12@s.whatsapp.net`), or an error when not logged in.
    pub fn own_jid(&self) -> Result<String, EngineError> {
        let client = self.connected_client()?;
        client
            .pn()
            .map(|j| j.to_string())
            .ok_or_else(|| EngineError::Internal("Not logged in".into()))
    }

    /// Profile picture (preview thumbnail or full size) of a user, group or the account itself.
    /// `Ok(None)` when there is none or it is hidden by the owner's privacy settings.
    pub fn profile_picture(&self, jid: String, preview: bool) -> Result<Option<PictureRef>, EngineError> {
        let jid: Jid = jid
            .parse()
            .map_err(|e| EngineError::Invalid(format!("Invalid id: {e}")))?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            // 0.8.0 port: unverified variant and field names of ProfilePictureLookup.
            use whatsapp_rust::{ProfilePictureLookup, ProfilePictureRequest, ProfilePictureTarget, ProfilePictureType};
            let kind = if preview { ProfilePictureType::Preview } else { ProfilePictureType::Full };
            let request = ProfilePictureRequest::new(ProfilePictureTarget::Contact(&jid), kind);
            let lookup = tokio::time::timeout(Duration::from_secs(20), client.pictures().lookup(request))
                .await
                .map_err(|_| EngineError::Internal("Request timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))?;
            Ok(match lookup {
                ProfilePictureLookup::Found(p) => Some(PictureRef { id: p.id, url: p.url }),
                _ => None,
            })
        })
    }

    /// About text of a user (`None` when hidden or not set).
    pub fn user_about(&self, jid: String) -> Result<Option<String>, EngineError> {
        let jid: Jid = jid
            .parse()
            .map_err(|e| EngineError::Invalid(format!("Invalid id: {e}")))?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            let infos = tokio::time::timeout(Duration::from_secs(20), client.contacts().get_user_info(std::slice::from_ref(&jid)))
                .await
                .map_err(|_| EngineError::Internal("Request timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))?;
            Ok(infos.values().next().and_then(|i| i.status.clone()))
        })
    }

    /// The account's privacy settings (last seen, profile photo, About, groups, ...).
    pub fn privacy_settings(&self) -> Result<Vec<PrivacyEntry>, EngineError> {
        let client = self.connected_client()?;
        runtime().block_on(async move {
            let r = tokio::time::timeout(Duration::from_secs(20), client.fetch_privacy_settings())
                .await
                .map_err(|_| EngineError::Internal("Request timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))?;
            Ok(r.settings
                .iter()
                .map(|s| PrivacyEntry { category: s.category.as_str().to_string(), value: s.value.as_str().to_string() })
                .collect())
        })
    }

    /// Changes one privacy setting. `category` / `value` are the wire names from [`privacy_settings`].
    pub fn set_privacy(&self, category: String, value: String) -> Result<(), EngineError> {
        use whatsapp_rust::wacore::iq::privacy::{PrivacyCategory, PrivacyValue};
        let cat = PrivacyCategory::from(category.as_str());
        let val = PrivacyValue::from(value.as_str());
        if !cat.is_valid_value(&val) {
            return Err(EngineError::Invalid(format!("{category} does not accept {value}")));
        }
        let client = self.connected_client()?;
        runtime().block_on(async move {
            tokio::time::timeout(Duration::from_secs(30), client.set_privacy_setting(cat, val))
                .await
                .map_err(|_| EngineError::Internal("Request timed out".into()))?
                .map(|_| ())
                .map_err(|e| EngineError::Internal(error_chain(&e)))
        })
    }

    /// Posts a status update (text, photo or video) to the given contacts and returns its message id.
    pub fn post_status(&self, s: OutgoingStatus) -> Result<String, EngineError> {
        let recipients: Vec<Jid> = s.recipients.iter().filter_map(|r| r.parse::<Jid>().ok()).collect();
        if recipients.is_empty() {
            return Err(EngineError::Invalid("There are no contacts to share the status with".into()));
        }
        let client = self.connected_client()?;
        match s.kind.as_str() {
            "text" => runtime().block_on(async move {
                tokio::time::timeout(
                    Duration::from_secs(60),
                    client.status().send_text(
                        &s.text,
                        s.background_argb,
                        wa::message::extended_text_message::FontType::SYSTEM,
                        &recipients,
                        Default::default(),
                    ),
                )
                .await
                .map_err(|_| EngineError::Internal("Send timed out".into()))?
                .map(|sent| sent.message_id.to_string())
                .map_err(|e| EngineError::Internal(error_chain(&e)))
            }),
            "image" | "video" => {
                let media_type = media_type_of(&s.kind)?;
                let len = std::fs::metadata(&s.path).map_err(|e| EngineError::Invalid(format!("Cannot read file: {e}")))?.len();
                if len > MAX_UPLOAD_BYTES {
                    return Err(EngineError::Invalid("File too large (limit 256 MB)".into()));
                }
                let data = std::fs::read(&s.path).map_err(|e| EngineError::Invalid(format!("Cannot read file: {e}")))?;
                runtime().block_on(async move {
                    let upload = tokio::time::timeout(Duration::from_secs(600), client.upload(data, media_type, Default::default()))
                        .await
                        .map_err(|_| EngineError::Internal("Upload timed out".into()))?
                        .map_err(|e| EngineError::Internal(e.to_string()))?;
                    let caption = non_empty(s.caption);
                    let sent = if s.kind == "image" {
                        tokio::time::timeout(
                            Duration::from_secs(60),
                            client.status().send_image(upload, s.thumbnail, caption.as_deref(), &recipients, Default::default()),
                        )
                        .await
                    } else {
                        tokio::time::timeout(
                            Duration::from_secs(60),
                            client.status().send_video(upload, s.thumbnail, s.duration_secs, caption.as_deref(), &recipients, Default::default()),
                        )
                        .await
                    };
                    sent.map_err(|_| EngineError::Internal("Send timed out".into()))?
                        .map(|r| r.message_id.to_string())
                        .map_err(|e| EngineError::Internal(error_chain(&e)))
                })
            }
            other => Err(EngineError::Invalid(format!("Unknown status kind {other}"))),
        }
    }

    /// The phone number (digits) behind an anonymous (LID) id, from the account's id map; empty when it is not known.
    pub fn phone_for_lid(&self, jid: String) -> String {
        let Ok(j) = jid.parse::<Jid>() else { return String::new() };
        let Ok(client) = self.connected_client() else { return String::new() };
        runtime().block_on(async move {
            tokio::time::timeout(Duration::from_secs(5), client.get_lid_pn_entry(&j))
                .await
                .ok()
                .and_then(|r| r.ok())
                .flatten()
                .map(|e| e.phone_number.to_string())
                .unwrap_or_default()
        })
    }

    /// Creates a group with the given members (the creator is added by the server) and returns its id.
    pub fn create_group(&self, subject: String, participants: Vec<String>) -> Result<String, EngineError> {
        use whatsapp_rust::features::{GroupCreateOptions, GroupParticipantOptions};
        let jids: Vec<Jid> = participants
            .iter()
            .map(|p| p.parse::<Jid>().map_err(|e| EngineError::Invalid(format!("Invalid id: {e}"))))
            .collect::<Result<_, _>>()?;
        if jids.is_empty() {
            return Err(EngineError::Invalid("Pick at least one member".into()));
        }
        let client = self.connected_client()?;
        runtime().block_on(async move {
            // The options struct is non_exhaustive in 0.8.0: build it through its constructor and builder method.
            let options = GroupCreateOptions::new(subject)
                .with_participants(jids.into_iter().map(GroupParticipantOptions::new).collect());
            let created = tokio::time::timeout(Duration::from_secs(30), client.groups().create_group(options))
                .await
                .map_err(|_| EngineError::Internal("Request timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))?;
            Ok(created.metadata.id.to_string())
        })
    }

    /// Business profile of an account (`None` when it is not a business account).
    pub fn business_profile(&self, jid: String) -> Result<Option<BusinessInfo>, EngineError> {
        let jid: Jid = jid
            .parse()
            .map_err(|e| EngineError::Invalid(format!("Invalid id: {e}")))?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            let p = tokio::time::timeout(Duration::from_secs(20), client.get_business_profile(&jid))
                .await
                .map_err(|_| EngineError::Internal("Request timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))?;
            let Some(p) = p else { return Ok(None) };
            // One "day|mode|open|close" entry per configured day (minutes since midnight); the app formats them.
            let hours = p
                .business_hours
                .business_config
                .as_ref()
                .map(|cfgs| {
                    cfgs.iter()
                        .map(|c| {
                            format!(
                                "{}|{}|{}|{}",
                                c.day_of_week.as_str(),
                                c.mode.as_str(),
                                c.open_time.map(|v| v.to_string()).unwrap_or_default(),
                                c.close_time.map(|v| v.to_string()).unwrap_or_default()
                            )
                        })
                        .collect::<Vec<_>>()
                })
                .unwrap_or_default();
            Ok(Some(BusinessInfo {
                description: p.description.clone(),
                email: p.email.clone().unwrap_or_default(),
                address: p.address.clone().unwrap_or_default(),
                websites: p.website.clone(),
                categories: p.categories.iter().map(|c| c.name.clone()).filter(|n| !n.is_empty()).collect(),
                hours,
                timezone: p.business_hours.timezone.clone().unwrap_or_default(),
            }))
        })
    }

    /// Change the display name (push name) shown to others.
    pub fn set_display_name(&self, name: String) -> Result<(), EngineError> {
        let client = self.connected_client()?;
        runtime().block_on(async move {
            tokio::time::timeout(Duration::from_secs(30), client.profile().set_push_name(&name))
                .await
                .map_err(|_| EngineError::Internal("Request timed out".into()))?
                .map(|_| ())
                .map_err(|e| EngineError::Internal(error_chain(&e)))
        })
    }

    /// Change the About text.
    pub fn set_about(&self, text: String) -> Result<(), EngineError> {
        let client = self.connected_client()?;
        runtime().block_on(async move {
            tokio::time::timeout(Duration::from_secs(30), client.profile().set_status_text(&text))
                .await
                .map_err(|_| EngineError::Internal("Request timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))
        })
    }

    /// Set the own profile picture from a JPEG (the caller crops it square, 640x640).
    pub fn set_profile_picture(&self, jpeg: Vec<u8>) -> Result<(), EngineError> {
        if jpeg.is_empty() {
            return Err(EngineError::Invalid("Empty picture".into()));
        }
        let client = self.connected_client()?;
        runtime().block_on(async move {
            tokio::time::timeout(Duration::from_secs(60), client.profile().set_profile_picture(jpeg))
                .await
                .map_err(|_| EngineError::Internal("Request timed out".into()))?
                .map(|_| ())
                .map_err(|e| EngineError::Internal(error_chain(&e)))
        })
    }

    pub fn remove_profile_picture(&self) -> Result<(), EngineError> {
        let client = self.connected_client()?;
        runtime().block_on(async move {
            tokio::time::timeout(Duration::from_secs(30), client.profile().remove_profile_picture())
                .await
                .map_err(|_| EngineError::Internal("Request timed out".into()))?
                .map(|_| ())
                .map_err(|e| EngineError::Internal(error_chain(&e)))
        })
    }

    /// Channels (newsletters) this account follows.
    pub fn list_channels(&self) -> Result<Vec<ChannelInfo>, EngineError> {
        let client = self.connected_client()?;
        runtime().block_on(async move {
            let list = tokio::time::timeout(Duration::from_secs(30), client.newsletter().list_subscribed())
                .await
                .map_err(|_| EngineError::Internal("Request timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))?;
            Ok(list
                .iter()
                .map(|m| {
                    let verification = format!("{:?}", m.verification).to_lowercase();
                    ChannelInfo {
                        jid: m.jid.to_string(),
                        name: m.name.clone(),
                        description: m.description.clone().unwrap_or_default(),
                        subscribers: m.subscriber_count,
                        verified: verification.contains("verified") && !verification.contains("unverified"),
                        picture_url: String::new(),
                    }
                })
                .collect())
        })
    }

    /// Communities (parent groups) this account participates in, sorted by name.
    pub fn list_communities(&self) -> Result<Vec<CommunityInfo>, EngineError> {
        let client = self.connected_client()?;
        runtime().block_on(async move {
            let map = tokio::time::timeout(Duration::from_secs(30), client.community().list_participating())
                .await
                .map_err(|_| EngineError::Internal("Community lookup timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))?;
            let mut list: Vec<CommunityInfo> = map
                .into_iter()
                .map(|g| CommunityInfo { jid: g.id.to_string(), name: g.subject.unwrap_or_default() })
                .collect();
            list.sort_by(|a, b| a.name.to_lowercase().cmp(&b.name.to_lowercase()));
            Ok(list)
        })
    }

    /// Groups linked to one community: announcement group first, then the general chat, then the rest by name.
    pub fn community_groups(&self, community_jid: String) -> Result<Vec<CommunityGroupInfo>, EngineError> {
        let jid: Jid = community_jid
            .parse()
            .map_err(|e| EngineError::Invalid(format!("Invalid community id: {e}")))?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            // The community query (GraphQL) is rejected by the server for some accounts (code 400). Then fall back to
            // the groups we are in ourselves that are linked to this community (unjoined subgroups are not listed).
            let primary = tokio::time::timeout(Duration::from_secs(30), client.community().get_subgroups(&jid)).await;
            let mut list: Vec<CommunityGroupInfo> = match primary {
                Ok(Ok(groups)) => groups
                    .into_iter()
                    .map(|g| CommunityGroupInfo {
                        jid: g.id.to_string(),
                        name: g.subject,
                        announcement: g.is_default_sub_group,
                        general: g.is_general_chat,
                        members: g.participant_count.unwrap_or(0),
                    })
                    .collect(),
                _ => {
                    let all = tokio::time::timeout(Duration::from_secs(30), client.groups().list_participating())
                        .await
                        .map_err(|_| EngineError::Internal("Community lookup timed out".into()))?
                        .map_err(|e| EngineError::Internal(error_chain(&e)))?;
                    all.into_iter()
                        .filter(|g| g.parent_group_jid().as_ref() == Some(&&jid))
                        .map(|g| CommunityGroupInfo {
                            jid: g.id.to_string(),
                            name: g.subject.clone().unwrap_or_default(),
                            announcement: g.is_default_sub_group(),
                            general: g.is_general_chat(),
                            members: g.participant_count.unwrap_or(0),
                        })
                        .collect()
                }
            };
            list.sort_by(|a, b| {
                (!a.announcement, !a.general, a.name.to_lowercase())
                    .cmp(&(!b.announcement, !b.general, b.name.to_lowercase()))
            });
            Ok(list)
        })
    }

    /// Shares a contact card (a vCard whose `waid` lets the receiver message that number). Returns the message id.
    pub fn send_contact(&self, chat_jid: String, name: String, phone: String) -> Result<String, EngineError> {
        let jid = parse_jid(&chat_jid)?;
        let client = self.connected_client()?;
        let digits: String = phone.chars().filter(|c| c.is_ascii_digit()).collect();
        if digits.is_empty() {
            return Err(EngineError::Invalid("This contact has no phone number".into()));
        }
        // vCard text values: backslash, separators and line breaks must be escaped.
        let safe = name.replace('\\', "\\\\").replace(';', "\\;").replace(',', "\\,").replace(['\r', '\n'], " ");
        let vcard = format!("BEGIN:VCARD\nVERSION:3.0\nN:;{safe};;;\nFN:{safe}\nTEL;type=CELL;type=VOICE;waid={digits}:+{digits}\nEND:VCARD");
        let msg = mk(|v: &mut wa::Message| {
            v.contact_message = whatsapp_rust::protobuf::MessageField::some(mk(|c: &mut wa::message::ContactMessage| {
                c.display_name = Some(name);
                c.vcard = Some(vcard);
            }));
        });
        runtime().block_on(async move {
            tokio::time::timeout(Duration::from_secs(30), client.send_message(&jid, msg))
                .await
                .map_err(|_| EngineError::Internal("Send timed out".into()))?
                .map(|sent| sent.message_id.to_string())
                .map_err(|e| EngineError::Internal(e.to_string()))
        })
    }

    pub fn is_blocked(&self, user_jid: String) -> Result<bool, EngineError> {
        let jid = parse_jid(&user_jid)?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            tokio::time::timeout(Duration::from_secs(20), client.blocking().is_blocked(&jid))
                .await
                .map_err(|_| EngineError::Internal("Block list lookup timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))
        })
    }

    pub fn set_blocked(&self, user_jid: String, blocked: bool) -> Result<(), EngineError> {
        let jid = parse_jid(&user_jid)?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            let work = async {
                if blocked {
                    client.blocking().block(&jid).await
                } else {
                    client.blocking().unblock(&jid).await
                }
            };
            tokio::time::timeout(Duration::from_secs(30), work)
                .await
                .map_err(|_| EngineError::Internal("Blocking timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))
        })
    }

    /// Groups that have any of `ids` (one person's number id and/or anonymous id) as a member. Uses the cached member
    /// lists where there are any; a group that cannot be read is left out.
    pub fn common_groups(&self, ids: Vec<String>) -> Result<Vec<CommonGroup>, EngineError> {
        let users: Vec<String> = ids.iter().filter_map(|i| parse_jid(i).ok()).map(|j| j.user.to_string()).collect();
        let client = self.connected_client()?;
        runtime().block_on(async move {
            let all = tokio::time::timeout(Duration::from_secs(30), client.groups().list_participating())
                .await
                .map_err(|_| EngineError::Internal("Group list timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))?;
            let mut found = Vec::new();
            for g in all {
                let Ok(Ok(info)) = tokio::time::timeout(Duration::from_secs(10), client.groups().routing_info(&g.id)).await else {
                    continue;
                };
                let member = info.participants.iter().any(|p| {
                    users.iter().any(|u| p.user.to_string() == *u)
                        || info
                            .phone_jid_for_lid_user(&p.user)
                            .is_some_and(|pn| users.iter().any(|u| pn.user.to_string() == *u))
                });
                if member {
                    found.push(CommonGroup { jid: g.id.to_string(), name: g.subject.clone().unwrap_or_default() });
                }
            }
            found.sort_by(|a, b| a.name.to_lowercase().cmp(&b.name.to_lowercase()));
            Ok(found)
        })
    }

    /// Upload a local file and send it as an image / video / document message.
    /// Blocks (up to ~10 min); call from a background thread. Returns the message id.
    pub fn send_media(&self, m: OutgoingMedia) -> Result<String, EngineError> {
        let OutgoingMedia { chat_id, kind, path, mimetype, file_name, caption, thumbnail, duration_secs, voice, forwarded, waveform, origin } = m;
        let jid: Jid = chat_id
            .parse()
            .map_err(|e| EngineError::Invalid(format!("Invalid chat id: {e}")))?;
        let client = self.connected_client()?;
        let media_type = media_type_of(&kind)?;
        let len = std::fs::metadata(&path)
            .map_err(|e| EngineError::Invalid(format!("Cannot read file: {e}")))?
            .len();
        if len > MAX_UPLOAD_BYTES {
            return Err(EngineError::Invalid("File too large (limit 256 MB)".into()));
        }
        let data = std::fs::read(&path).map_err(|e| EngineError::Invalid(format!("Cannot read file: {e}")))?;
        runtime().block_on(async move {
            let upload = tokio::time::timeout(Duration::from_secs(600), client.upload(data, media_type, Default::default()))
                .await
                .map_err(|_| EngineError::Internal("Upload timed out".into()))?
                .map_err(|e| EngineError::Internal(e.to_string()))?;
            let caption = non_empty(caption);
            let mimetype = non_empty(mimetype);
            let thumb = if thumbnail.is_empty() { None } else { Some(thumbnail) };
            let ctx_info = || if forwarded { Some(Box::new(forward_context(origin.as_ref()))) } else { None };
            let msg = match kind.as_str() {
                "sticker" => mk(|v: &mut wa::Message| { v.sticker_message = whatsapp_rust::protobuf::MessageField::some(mk(|v: &mut wa::message::StickerMessage| { v.url = Some(upload.url); v.direct_path = Some(upload.direct_path); v.media_key = Some(upload.media_key.to_vec()); v.file_enc_sha256 = Some(upload.file_enc_sha256.to_vec()); v.file_sha256 = Some(upload.file_sha256.to_vec()); v.file_length = Some(upload.file_length); v.mimetype = Some("image/webp".to_string()); v.width = Some(512); v.height = Some(512); v.is_animated = Some(false); v.context_info = if forwarded {
                            whatsapp_rust::protobuf::MessageField::some(forward_context(origin.as_ref()))
                        } else {
                            Default::default()
                        }; })); }),
                "image" => media::image_message(
                    upload,
                    mk(|v: &mut ImageOptions| { v.caption = caption; v.mimetype = mimetype; v.jpeg_thumbnail = thumb; v.context_info = ctx_info(); }),
                ),
                "video" => media::video_message(
                    upload,
                    mk(|v: &mut VideoOptions| { v.caption = caption; v.mimetype = mimetype; v.jpeg_thumbnail = thumb; v.duration_seconds = if duration_secs > 0 { Some(duration_secs) } else { None }; v.context_info = ctx_info(); }),
                ),
                "audio" => media::audio_message(
                    upload,
                    mk(|v: &mut AudioOptions| { v.mimetype = mimetype; v.duration_seconds = if duration_secs > 0 { Some(duration_secs) } else { None }; v.ptt = Some(voice); v.waveform = if voice && !waveform.is_empty() { Some(waveform) } else { None }; v.context_info = ctx_info(); }),
                ),
                _ => media::document_message(
                    upload,
                    mk(|v: &mut DocumentOptions| { v.caption = caption; v.mimetype = mimetype; v.file_name = non_empty(file_name); v.jpeg_thumbnail = thumb; v.context_info = ctx_info(); }),
                ),
            };
            tokio::time::timeout(Duration::from_secs(60), client.send_message(&jid, msg))
                .await
                .map_err(|_| EngineError::Internal("Send timed out".into()))?
                .map(|sent| sent.message_id.to_string())
                .map_err(|e| EngineError::Internal(e.to_string()))
        })
    }

    /// Download + decrypt an incoming attachment to `dest_path` (streamed to disk, written
    /// to `<dest>.part` first). Blocks; call from a background thread.
    pub fn download_media(&self, media: MediaInfo, dest_path: String) -> Result<(), EngineError> {
        let client = self.connected_client()?;
        let media_type = media_type_of(&media.kind)?;
        // Channel (newsletter) media is not end-to-end encrypted: no media key, only the SHA-256 of the plain file.
        // 0.8.0 builds the parameters through validated constructors (they return a Result).
        let params = // Channel media is not encrypted, even when a post carries a key: there is then no encrypted-file checksum.
            if media.media_key.is_empty() || media.file_enc_sha256.is_empty() {
            DownloadParams::plaintext(media.direct_path.clone(), &media.file_sha256, media.file_length, media_type)
                .map_err(|e| EngineError::Internal(e.to_string()))?
        } else {
            DownloadParams::encrypted(
                media.direct_path.clone(),
                &media.media_key,
                &media.file_sha256,
                &media.file_enc_sha256,
                media.file_length,
                media_type,
            )
            .map_err(|e| EngineError::Internal(e.to_string()))?
        };
        let tmp = format!("{dest_path}.part");
        let file = std::fs::OpenOptions::new()
            .create(true)
            .write(true)
            .truncate(true)
            .open(&tmp)
            .map_err(|e| EngineError::Internal(format!("Cannot write file: {e}")))?;
        let result = runtime().block_on(async {
            tokio::time::timeout(
                Duration::from_secs(900),
                client.download_to_writer(&params, file, DownloadLimits::default()), // 0.8.0 port: unverified signature
            )
            .await
        });
        match result {
            Ok(Ok(_)) => std::fs::rename(&tmp, &dest_path)
                .map_err(|e| EngineError::Internal(format!("Cannot save file: {e}"))),
            Ok(Err(e)) => {
                let _ = std::fs::remove_file(&tmp);
                Err(EngineError::Internal(e.to_string()))
            }
            Err(_) => {
                let _ = std::fs::remove_file(&tmp);
                Err(EngineError::Internal("Download timed out".into()))
            }
        }
    }

    /// Send a read receipt. `sender_jid` is the message author for groups, empty for 1:1 chats.
    pub fn mark_read(
        &self,
        chat_jid: String,
        sender_jid: String,
        message_ids: Vec<String>,
    ) -> Result<(), EngineError> {
        let chat: Jid = chat_jid
            .parse()
            .map_err(|e| EngineError::Invalid(format!("Invalid chat id: {e}")))?;
        let sender: Option<Jid> = if sender_jid.is_empty() {
            None
        } else {
            Some(
                sender_jid
                    .parse()
                    .map_err(|e| EngineError::Invalid(format!("Invalid sender id: {e}")))?,
            )
        };
        let client = self.connected_client()?;
        runtime().block_on(async move {
            let ids: Vec<&str> = message_ids.iter().map(String::as_str).collect();
            tokio::time::timeout(
                Duration::from_secs(20),
                client.mark_as_read(&chat, sender.as_ref(), &ids),
            )
            .await
            .map_err(|_| EngineError::Internal("Read receipt timed out".into()))?
            .map_err(|e| EngineError::Internal(e.to_string()))
        })
    }

    /// Stop and delete the local session database.
    pub fn clear_session(&self) -> Result<(), EngineError> {
        self.stop();
        for name in ["whatsapp.db", "whatsapp.db-wal", "whatsapp.db-shm", "whatsapp.db-journal"] {
            match std::fs::remove_file(self.data_dir.join(name)) {
                Ok(()) => {}
                Err(e) if e.kind() == std::io::ErrorKind::NotFound => {}
                Err(e) => return Err(EngineError::Internal(e.to_string())),
            }
        }
        Ok(())
    }
}

async fn run_bot(
    db: PathBuf,
    phone: Option<String>,
    listener: Arc<dyn EngineListener>,
    slot: ClientSlot,
) -> anyhow::Result<()> {
    // NOTE: pass the store by value; `Arc<SqliteStore>` does not implement `Backend` (0.7.0 and later).
    let store = SqliteStore::open(db.to_string_lossy().as_ref())
        .await
        .map_err(|e| anyhow::anyhow!("{e}"))?;

    let mut builder = Bot::builder()
        .with_backend(store)
        .with_transport_factory(TokioWebSocketTransportFactory::new())
        .with_http_client(UreqHttpClient::new())
        .with_runtime(TokioRuntime)
        // 0.8.0 defaults to a bounded mailbox (256 waiting, 16 concurrent) that drops events when full; a chat app must
        // not lose messages in a burst, so keep the unbounded spawn-per-callback delivery of 0.7.
        .with_event_delivery(whatsapp_rust::EventDelivery::ConcurrentUnbounded);

    if let Some(phone_number) = phone {
        builder = builder.with_pair_code(PairCodeOptions {
            phone_number,
            // User decision: register as an Electron companion (see docs/known-limitations.md).
            platform_id: Some(CompanionWebClientType::Electron),
            ..Default::default()
        });
    }

    let msg_listener = listener.clone();
    let bot = builder
        .on_message(move |ctx| {
            let l = msg_listener.clone();
            async move {
                let info = &ctx.info;
                if let Some(target) = revoke_target(&ctx.message) {
                    l.on_event(EngineEvent::MessageRevoked {
                        chat_id: info.source.chat.to_string(),
                        message_id: target,
                    });
                    return;
                }
                // A deleted channel post arrives as an empty message under its own id.
                if info.edit == whatsapp_rust::wacore::types::message::EditAttribute::AdminRevoke
                    && info.source.chat.to_string().ends_with("@newsletter")
                {
                    l.on_event(EngineEvent::MessageRevoked {
                        chat_id: info.source.chat.to_string(),
                        message_id: info.id.to_string(),
                    });
                    return;
                }
                if let Some((target, new_text)) = edit_target(&ctx.message) {
                    l.on_event(EngineEvent::MessageEdited {
                        chat_id: info.source.chat.to_string(),
                        message_id: target,
                        new_text,
                    });
                    return;
                }
                if let Some(pin) = ctx.message.pin_in_chat_message.as_option() {
                    let target = pin.key.as_option().and_then(|k| k.id.clone()).unwrap_or_default();
                    let unpin = format!("{pin:?}").to_lowercase().contains("unpin");
                    let duration = ctx
                        .message
                        .message_context_info
                        .as_option()
                        .and_then(|c| c.message_add_on_duration_in_secs)
                        .unwrap_or(0);
                    if !target.is_empty() {
                        l.on_event(EngineEvent::MessagePinned {
                            chat_id: info.source.chat.to_string(),
                            target_id: target,
                            pin: !unpin,
                            duration_secs: if unpin { 0 } else { duration },
                            by: info.source.sender.to_string(),
                        });
                    }
                    return;
                }
                if let Some((poll_id, payload, iv, ts)) = poll_vote_of(&ctx.message) {
                    l.on_event(EngineEvent::PollVote {
                        chat_id: info.source.chat.to_string(),
                        poll_id,
                        voter_id: info.source.sender.to_string(),
                        enc_payload: payload,
                        enc_iv: iv,
                        timestamp_ms: if ts > 0 { ts } else { info.timestamp.as_millis() as i64 },
                    });
                    return;
                }
                if let Some((target, emoji)) = reaction_target(&ctx.message) {
                    l.on_event(EngineEvent::ReactionReceived {
                        chat_id: info.source.chat.to_string(),
                        message_id: target,
                        sender_id: info.source.sender.to_string(),
                        emoji,
                        from_me: info.source.is_from_me,
                    });
                    return;
                }
                if let Some(ev) = message_event(
                    info.source.chat.to_string(),
                    info.source.sender.to_string(),
                    info.id.to_string(),
                    info.timestamp.as_millis() as i64,
                    info.source.is_from_me,
                    info.source.is_group,
                    info.push_name.to_string(),
                    &ctx.message,
                    false,
                ) {
                    l.on_event(ev);
                    if let Some(pi) = poll_info_event(&info.source.chat.to_string(), &info.id, &ctx.message) {
                        l.on_event(pi);
                    }
                    if info.source.chat.to_string().ends_with("@newsletter") {
                        if let Some(sid) = number_after(&format!("{info:?}"), "server_id") {
                            l.on_event(EngineEvent::ServerId {
                                chat_id: info.source.chat.to_string(),
                                message_id: info.id.to_string(),
                                server_id: sid,
                            });
                        }
                    }
                    if let Some((url, title, description)) = extract_preview(&ctx.message) {
                        l.on_event(EngineEvent::LinkPreview {
                            chat_id: info.source.chat.to_string(),
                            message_id: info.id.to_string(),
                            url,
                            title,
                            description,
                        });
                    }
                }
            }
        })
        .on_event(move |event, _client| {
            let l = listener.clone();
            async move { forward(&l, &event) }
        })
        .build()
        .await
        .map_err(|e| anyhow::anyhow!("{e}"))?;

    if let Ok(mut g) = slot.lock() {
        *g = Some(bot.client());
    }
    // Runs until logout or `Client::disconnect`.
    bot.run().await;
    if let Ok(mut g) = slot.lock() {
        *g = None;
    }
    Ok(())
}

fn forward(l: &Arc<dyn EngineListener>, ev: &Event) {
    let out = match ev {
        Event::IncomingCall(c) => {
            handle_incoming_call(l, c);
            return;
        }
        Event::PairingCode(pc) => EngineEvent::PairingCode {
            code: pc.code.clone(),
            timeout_secs: pc.timeout.as_secs(),
        },
        Event::NewsletterLiveUpdate(u) => match parse_live_update(&format!("{u:?}")) {
            Some((chat_id, posts)) => EngineEvent::LiveReactions { chat_id, posts },
            None => return,
        },
        Event::ChatPresence(u) => match parse_chat_presence(&format!("{u:?}")) {
            Some((chat_id, sender_id, state)) => EngineEvent::Typing { chat_id, sender_id, state },
            None => return,
        },
        Event::Receipt(r) => {
            let kind = match r.r#type {
                ReceiptType::Delivered => "delivered",
                ReceiptType::Read | ReceiptType::Played => "read",
                _ => return,
            };
            EngineEvent::ReceiptReceived {
                chat_id: r.source.chat.to_string(),
                message_ids: r.message_ids.iter().map(|m| m.to_string()).collect(),
                kind: kind.into(),
                participant: r.source.sender.to_string(),
            }
        }
        Event::HistorySync(lazy) => {
            forward_history(l, lazy);
            return;
        }
        Event::PairSuccess(_) => EngineEvent::Paired,
        Event::PairError(e) => EngineEvent::PairFailed { reason: format!("{e:?}") },
        Event::Connected(_) => EngineEvent::Connected,
        Event::Disconnected(_) => EngineEvent::Disconnected,
        Event::LoggedOut(_) => EngineEvent::LoggedOut,
        Event::ConnectFailure(e) => EngineEvent::Fatal { reason: format!("{e:?}") },
        Event::TemporaryBan(e) => EngineEvent::Fatal { reason: format!("{e:?}") },
        _ => return,
    };
    l.on_event(out);
}

impl Engine {
    fn connected_client(&self) -> Result<Arc<Client>, EngineError> {
        self.client
            .lock()
            .ok()
            .and_then(|g| g.clone())
            .ok_or_else(|| EngineError::Internal("Not connected".into()))
    }
}

fn parse_jid(s: &str) -> Result<Jid, EngineError> {
    s.parse().map_err(|e| EngineError::Invalid(format!("Invalid id: {e}")))
}

fn non_empty(s: String) -> Option<String> {
    if s.is_empty() { None } else { Some(s) }
}

fn media_type_of(kind: &str) -> Result<MediaType, EngineError> {
    match kind {
        "image" => Ok(MediaType::Image),
        "video" => Ok(MediaType::Video),
        "audio" => Ok(MediaType::Audio),
        "document" => Ok(MediaType::Document),
        // Stickers travel like images (same encryption keys and upload path).
        "sticker" => Ok(MediaType::Image),
        other => Err(EngineError::Invalid(format!("Unsupported media kind: {other}"))),
    }
}

#[allow(clippy::too_many_arguments)]
fn media_info(
    kind: &str,
    mimetype: Option<String>,
    file_name: Option<String>,
    caption: Option<String>,
    file_length: Option<u64>,
    direct_path: Option<String>,
    media_key: Option<Vec<u8>>,
    file_sha256: Option<Vec<u8>>,
    file_enc_sha256: Option<Vec<u8>>,
    thumbnail: Option<Vec<u8>>,
    duration_secs: Option<u32>,
    voice: bool,
) -> MediaInfo {
    MediaInfo {
        kind: kind.into(),
        mimetype: mimetype.unwrap_or_default(),
        file_name: file_name.unwrap_or_default(),
        caption: caption.unwrap_or_default(),
        file_length: file_length.unwrap_or(0),
        direct_path: direct_path.unwrap_or_default(),
        media_key: media_key.unwrap_or_default(),
        file_sha256: file_sha256.unwrap_or_default(),
        file_enc_sha256: file_enc_sha256.unwrap_or_default(),
        thumbnail: thumbnail.unwrap_or_default(),
        duration_secs: duration_secs.unwrap_or(0),
        voice,
    }
}

/// One post of a channel's history with its reaction counts.
struct HistPost {
    message_id: String,
    server_id: u64,
    timestamp: u64,
    reactions: Vec<ReactionCount>,
    deleted: bool,
}

/// Channel history asked the way WhatsApp Web, Baileys and whatsmeow ask for it: addressed to the server (not to the
/// channel) with `<messages type="jid" jid="..." count="N"/>`. The upstream `newsletter().get_messages` sends the
/// request to the channel itself without those attributes, which the server never answers.
async fn channel_history(
    client: &whatsapp_rust::client::Client,
    jid: &Jid,
    count: u32,
    secs: u64,
) -> Result<Vec<HistPost>, EngineError> {
    let server: Jid = "s.whatsapp.net"
        .parse()
        .map_err(|e| EngineError::Internal(format!("server id: {e}")))?;
    let node = NodeBuilder::new("messages")
        .attr("type", "jid")
        .attr("jid", jid.to_string())
        .attr("count", count)
        .build();
    let iq = InfoQuery::get("newsletter", server, Some(NodeContent::Nodes(vec![node])));
    let resp = tokio::time::timeout(Duration::from_secs(secs), client.send_iq(iq))
        .await
        .map_err(|_| EngineError::Internal(format!("Request timed out after {secs} s")))?
        .map_err(|e| EngineError::Internal(error_chain(&e)))?;
    let root = resp.get();
    let Some(messages) = root.get_optional_child("messages") else {
        return Ok(Vec::new());
    };
    let mut out = Vec::new();
    if let Some(children) = messages.children() {
        for m in children.iter().filter(|n| n.tag.as_ref() == "message") {
            let Some(server_id) = m
                .get_attr("server_id")
                .map(|v| v.as_str())
                .and_then(|s| s.parse::<u64>().ok())
            else {
                continue;
            };
            let message_id = m.get_attr("id").map(|v| v.as_str().into_owned()).unwrap_or_default();
            let timestamp = m
                .get_attr("t")
                .map(|v| v.as_str())
                .and_then(|s| s.parse::<u64>().ok())
                .unwrap_or(0);
            let mut reactions = Vec::new();
            if let Some(rn) = m.get_optional_child("reactions") {
                if let Some(rc) = rn.children() {
                    for r in rc.iter().filter(|n| n.tag.as_ref() == "reaction") {
                        let Some(code) = r
                            .get_attr("code")
                            .map(|v| v.as_str())
                            .filter(|c| !c.is_empty())
                            .map(|c| c.into_owned())
                        else {
                            continue;
                        };
                        let count = r
                            .get_attr("count")
                            .map(|v| v.as_str())
                            .and_then(|c| c.parse::<u64>().ok())
                            .unwrap_or(0);
                        reactions.push(ReactionCount { emoji: code, count });
                    }
                }
            }
            // edit="8" marks a revoked post.
            let deleted = m.get_attr("edit").is_some_and(|v| v.as_str() == "8");
            out.push(HistPost { message_id, server_id, timestamp, reactions, deleted });
        }
    }
    Ok(out)
}

fn poll_marker() -> MediaInfo {
    media_info("poll", None, None, None, None, None, None, None, None, None, None, false)
}

/// The poll definition of a message (any of the three poll creation message versions).
fn poll_of(msg: &wa::Message) -> Option<&wa::message::PollCreationMessage> {
    msg.poll_creation_message
        .as_option()
        .or_else(|| msg.poll_creation_message_v2.as_option())
        .or_else(|| msg.poll_creation_message_v3.as_option())
}

/// One "name<TAB>digits" line per shared contact (single card or several), or None for other messages.
fn contact_text(msg: &wa::Message) -> Option<String> {
    let line = |c: &wa::message::ContactMessage| {
        let vcard = c.vcard.clone().unwrap_or_default();
        let tel = vcard.lines().find(|l| l.to_ascii_uppercase().contains("TEL")).unwrap_or_default();
        let number = tel.rsplit(':').next().unwrap_or_default();
        let digits: String = number.chars().filter(|ch| ch.is_ascii_digit()).collect();
        let name = c.display_name.clone().unwrap_or_default().replace(['\t', '\n'], " ");
        format!("{name}\t{digits}")
    };
    if let Some(c) = msg.contact_message.as_option() {
        return Some(line(c));
    }
    let many = msg.contacts_array_message.as_option()?;
    Some(many.contacts.iter().map(line).collect::<Vec<_>>().join("\n"))
}

/// The id of the album header message when this message is one picture of a stacked set (message association "media album").
fn album_parent_of(msg: &wa::Message) -> String {
    let find = |m: &wa::Message| {
        m.message_context_info.as_option().and_then(|c| c.message_association.as_option()).and_then(|a| {
            let album = format!("{:?}", a.association_type).to_lowercase().replace('_', "").contains("mediaalbum");
            if album { a.parent_message_key.as_option().and_then(|k| k.id.clone()) } else { None }
        })
    };
    find(msg).or_else(|| find(base_of(msg))).unwrap_or_default()
}

/// WhatsApp sends a photo or video "dual upload" (the standard copy first, then an HD / original copy as a second message
/// whose message association points at the first). Official apps show one picture; showing both made the picture appear
/// twice, and on statuses the second copy had no caption. The associated copy is dropped; the first message stays.
fn is_dual_upload_copy(msg: &wa::Message) -> bool {
    let kind = |m: &wa::Message| {
        m.message_context_info
            .as_option()
            .and_then(|c| c.message_association.as_option())
            .map(|a| format!("{:?}", a.association_type).to_lowercase().replace('_', "").contains("dualupload"))
            .unwrap_or(false)
    };
    kind(msg) || kind(base_of(msg))
}

/// The core message under any wrappers (ephemeral / view-once / edited / document-with-caption via
/// upstream, plus device-sent and the poll v4 envelope). Polls, media and quotes sit on this message:
/// in a chat with disappearing messages they arrive wrapped, and reading the outer message dropped them.
fn base_of(msg: &wa::Message) -> &wa::Message {
    let mut cur = msg.get_base_message();
    for _ in 0..4 {
        let next = cur
            .poll_creation_message_v4
            .as_option()
            .and_then(|f| f.message.as_option())
            .or_else(|| cur.device_sent_message.as_option().and_then(|d| d.message.as_option()));
        match next {
            Some(inner) => cur = inner.get_base_message(),
            None => break,
        }
    }
    cur
}

/// The PollInfo event (options, selectable count, vote secret) for a poll message, if it is one.
fn poll_info_event(chat_id: &str, message_id: &str, msg: &wa::Message) -> Option<EngineEvent> {
    let p = poll_of(base_of(msg))?;
    let secret = msg
        .message_context_info
        .as_option()
        .and_then(|c| c.message_secret.clone())
        .or_else(|| {
            base_of(msg)
                .message_context_info
                .as_option()
                .and_then(|c| c.message_secret.clone())
        })
        .unwrap_or_default();
    Some(EngineEvent::PollInfo {
        chat_id: chat_id.to_string(),
        message_id: message_id.to_string(),
        options: p.options.iter().filter_map(|o| o.option_name.clone()).collect(),
        selectable: p.selectable_options_count.unwrap_or(1),
        secret,
        hide_names: p.hide_participant_name.unwrap_or(false),
        // `endTime` is when voting closes (seconds; treated as milliseconds when it is clearly too large for seconds).
        end_time_ms: match p.end_time.unwrap_or(0) {
            t if t <= 0 => 0,
            t if t > 10_000_000_000 => t,
            t => t * 1000,
        },
    })
}

/// (poll message id, encrypted payload, iv, sender timestamp ms) of a poll vote.
fn poll_vote_of(msg: &wa::Message) -> Option<(String, Vec<u8>, Vec<u8>, i64)> {
    let upd = msg.poll_update_message.as_option()?;
    let id = upd.poll_creation_message_key.as_option()?.id.clone()?;
    let vote = upd.vote.as_option()?;
    Some((id, vote.enc_payload.clone()?, vote.enc_iv.clone()?, upd.sender_timestamp_ms.unwrap_or(0)))
}

/// The number written after `key` in a Debug text (`server_id: 12`, `server_id: Some(12)`), if any.
fn number_after(dbg: &str, key: &str) -> Option<u64> {
    let i = dbg.find(key)?;
    let rest = &dbg[i + key.len()..];
    let digits: String = rest
        .chars()
        .skip_while(|c| !c.is_ascii_digit())
        .take_while(|c| c.is_ascii_digit())
        .collect();
    digits.parse().ok()
}

/// Reads the text of a Debug-quoted string (`"..."`) starting right after its opening quote.
fn read_debug_str(s: &str) -> String {
    let mut out = String::new();
    let mut chars = s.chars().peekable();
    while let Some(c) = chars.next() {
        match c {
            '"' => break,
            '\\' => match chars.next() {
                Some('u') => {
                    // \u{fe0f}
                    if chars.peek() == Some(&'{') {
                        chars.next();
                        let hex: String = chars.by_ref().take_while(|h| *h != '}').collect();
                        if let Some(ch) = u32::from_str_radix(&hex, 16).ok().and_then(char::from_u32) {
                            out.push(ch);
                        }
                    }
                }
                Some('n') => out.push('\n'),
                Some(other) => out.push(other),
                None => break,
            },
            other => out.push(other),
        }
    }
    out
}

/// (channel id, posts with reaction counts) out of the Debug text of a live-update event.
fn parse_live_update(dbg: &str) -> Option<(String, Vec<PostReactions>)> {
    let chat = dbg
        .split(|c: char| !(c.is_ascii_alphanumeric() || matches!(c, '@' | '.' | '-' | '_')))
        .find(|t| t.ends_with("@newsletter"))?
        .to_string();
    let mut posts = Vec::new();
    let mut rest = dbg;
    while let Some(i) = rest.find("server_id") {
        let after = &rest[i..];
        let server_id = number_after(after, "server_id")?;
        let next = after[9..].find("server_id").map(|n| n + 9).unwrap_or(after.len());
        let chunk = &after[..next];
        let mut reactions = Vec::new();
        let mut c = chunk;
        while let Some(j) = c.find("code: \"") {
            let tail = &c[j + 7..];
            let code = read_debug_str(tail);
            let count = number_after(tail, "count").unwrap_or(0);
            if !code.is_empty() {
                reactions.push(ReactionCount { emoji: code, count });
            }
            c = tail;
        }
        posts.push(PostReactions { message_id: server_id.to_string(), timestamp_secs: 0, server_id, reactions, deleted: false });
        rest = &after[next.max(9)..];
    }
    if posts.is_empty() { None } else { Some((chat, posts)) }
}

fn view_once_marker() -> MediaInfo {
    media_info("viewonce", None, None, None, None, None, None, None, None, None, None, false)
}

/// Image / video / audio / document attachments. View-once media is reported as a distinct kind
/// with no keys: it is never downloaded (WhatsApp's access restriction is respected).
fn extract_media(msg: &wa::Message) -> Option<MediaInfo> {
    // "Placeholder": the phone hides the real content from linked devices (view-once media, restricted chats).
    if msg.placeholder_message.is_set() {
        return Some(media_info("masked", None, None, None, None, None, None, None, None, None, None, false));
    }
    if msg.view_once_message.is_set() || msg.view_once_message_v2.is_set() {
        return Some(view_once_marker());
    }
    if msg.sticker_message.is_set() {
        let m = msg.sticker_message.clone().unwrap();
        return Some(media_info(
            "sticker", m.mimetype, None, None, m.file_length, m.direct_path, m.media_key,
            m.file_sha256, m.file_enc_sha256, None, None, false,
        ));
    }
    if msg.image_message.is_set() {
        let m = msg.image_message.clone().unwrap();
        if m.view_once.unwrap_or(false) {
            return Some(view_once_marker());
        }
        return Some(media_info(
            "image", m.mimetype, None, m.caption, m.file_length, m.direct_path, m.media_key,
            m.file_sha256, m.file_enc_sha256, m.jpeg_thumbnail, None, false,
        ));
    }
    if msg.video_message.is_set() {
        let m = msg.video_message.clone().unwrap();
        if m.view_once.unwrap_or(false) {
            return Some(view_once_marker());
        }
        // WhatsApp GIFs are short looping mp4 videos flagged `gif_playback`; the flag travels as the file name "GIF.mp4".
        let gif_name = if m.gif_playback.unwrap_or(false) { Some("GIF.mp4".to_string()) } else { None };
        return Some(media_info(
            "video", m.mimetype, gif_name, m.caption, m.file_length, m.direct_path, m.media_key,
            m.file_sha256, m.file_enc_sha256, m.jpeg_thumbnail, m.seconds, false,
        ));
    }
    if msg.audio_message.is_set() {
        let m = msg.audio_message.clone().unwrap();
        let voice = m.ptt.unwrap_or(false);
        return Some(media_info(
            "audio", m.mimetype, None, None, m.file_length, m.direct_path, m.media_key,
            m.file_sha256, m.file_enc_sha256, None, m.seconds, voice,
        ));
    }
    if msg.document_message.is_set() {
        let m = msg.document_message.clone().unwrap();
        let name = m.file_name.or(m.title);
        return Some(media_info(
            "document", m.mimetype, name, m.caption, m.file_length, m.direct_path, m.media_key,
            m.file_sha256, m.file_enc_sha256, m.jpeg_thumbnail, None, false,
        ));
    }
    None
}

/// The id of the message a "delete for everyone" protocol message points at.
fn revoke_target(msg: &wa::Message) -> Option<String> {
    let pm = msg.protocol_message.as_option()?;
    if pm.r#type != Some(wa::message::protocol_message::Type::REVOKE) {
        return None;
    }
    pm.key.as_option()?.id.clone()
}

/// (target message id, new text) when this is an "edit message" protocol message.
fn edit_target(msg: &wa::Message) -> Option<(String, String)> {
    let pm = msg.protocol_message.as_option()?;
    if pm.r#type != Some(wa::message::protocol_message::Type::MESSAGE_EDIT) {
        return None;
    }
    let id = pm.key.as_option()?.id.clone()?;
    let edited = pm.edited_message.as_option()?;
    let text = edited.text_content().map(str::to_string)?;
    Some((id, text))
}

/// (target message id, emoji) when this is a reaction (empty emoji = reaction removed).
fn reaction_target(msg: &wa::Message) -> Option<(String, String)> {
    let r = msg.reaction_message.as_option()?;
    let id = r.key.as_option()?.id.clone()?;
    Some((id, r.text.clone().unwrap_or_default()))
}

/// (url, title, description) of a link preview attached to a text message.
fn extract_preview(msg: &wa::Message) -> Option<(String, String, String)> {
    let et = msg.extended_text_message.as_option()?;
    let url = et.matched_text.clone().filter(|u| !u.is_empty())?;
    let title = et.title.clone().unwrap_or_default();
    let description = et.description.clone().unwrap_or_default();
    if title.is_empty() && description.is_empty() {
        return None;
    }
    Some((url, title, description))
}

/// Pulls (chat, sender, state) out of the Debug text of a chat-state event, so no upstream field names are needed.
fn parse_chat_presence(dbg: &str) -> Option<(String, String, String)> {
    let mut ids: Vec<String> = Vec::new();
    for tok in dbg.split(|c: char| !(c.is_ascii_alphanumeric() || matches!(c, '@' | '.' | ':' | '_' | '-'))) {
        let tok = tok.trim_end_matches('.');
        if tok.contains('@') && (tok.ends_with("s.whatsapp.net") || tok.ends_with("g.us") || tok.ends_with("@lid")) {
            ids.push(tok.to_string());
        }
    }
    let chat = ids.first()?.clone();
    let sender = ids.get(1).cloned().unwrap_or_else(|| chat.clone());
    let lower = dbg.to_ascii_lowercase();
    let state = if lower.contains("recording") || lower.contains("audio") {
        "recording"
    } else if lower.contains("composing") {
        "composing"
    } else {
        "paused"
    };
    Some((chat, sender, state.into()))
}

/// Builds the app-level event for a text/media message (live or from history sync).
#[allow(clippy::too_many_arguments)]
fn message_event(
    chat_id: String,
    sender_id: String,
    message_id: String,
    timestamp_ms: i64,
    from_me: bool,
    is_group: bool,
    push_name: String,
    msg: &wa::Message,
    historical: bool,
) -> Option<EngineEvent> {
    if is_dual_upload_copy(msg) {
        return None;
    }
    let base = base_of(msg);
    let poll = poll_of(base);
    let contact = contact_text(base);
    let text = match poll {
        Some(p) => Some(p.name.clone().unwrap_or_default()),
        None => contact.clone().or_else(|| msg.text_content().map(str::to_string)),
    };
    let media = if poll.is_some() {
        Some(poll_marker())
    } else if contact.is_some() {
        Some(media_info("contact", None, None, None, None, None, None, None, None, None, None, false))
    } else if msg.is_view_once() && !msg.placeholder_message.is_set() && !base.placeholder_message.is_set() {
        // Checked on the outer message: unwrapping drops the view-once wrapper. Never downloaded.
        Some(view_once_marker())
    } else {
        extract_media(base)
    };
    if text.is_none() && media.is_none() {
        return None;
    }
    let (reply_to_id, reply_to_sender, reply_to_text) = extract_quote(base);
    Some(EngineEvent::MessageReceived {
        chat_id,
        sender_id,
        message_id,
        text: text.unwrap_or_default(),
        timestamp_ms,
        from_me,
        is_group,
        push_name,
        media,
        reply_to_id,
        reply_to_sender,
        reply_to_text,
        forwarded: context_of(base).map(|c| c.is_forwarded.unwrap_or(false)).unwrap_or(false),
        mentions: context_of(base).map(|c| c.mentioned_jid.clone()).unwrap_or_default(),
        reply_to_chat: context_of(base).and_then(|c| c.remote_jid.clone()).unwrap_or_default(),
        album_parent_id: album_parent_of(msg),
        background_argb: base.extended_text_message.as_option().and_then(|t| t.background_argb).unwrap_or(0),
        mentions_all: context_of(base).map(|c| c.non_jid_mentions.unwrap_or(0) > 0).unwrap_or(false),
        reshared: context_of(base)
            .map(|c| {
                format!("{:?}", c.status_attribution_type).to_lowercase().contains("reshared")
                    || format!("{:?}", c.status_attributions).to_lowercase().contains("reshare")
            })
            .unwrap_or(false),
        historical,
    })
}

/// Replays a history sync blob as ordinary message events (flagged `historical`),
/// plus chat names and contact push names.
fn forward_history(l: &Arc<dyn EngineListener>, lazy: &LazyHistorySync) {
    let Some(hs) = lazy.get() else {
        return;
    };

    let mut names = Vec::new();
    for p in hs.pushnames.iter() {
        if let (Some(id), Some(name)) = (p.id.clone(), p.pushname.clone()) {
            if !name.is_empty() {
                names.push(ContactName { jid: id, name });
            }
        }
    }
    if !names.is_empty() {
        l.on_event(EngineEvent::ContactNames { names });
    }

    for conv in hs.conversations.iter() {
        let chat_id = conv.id.clone();
        if chat_id.is_empty() {
            continue;
        }
        if let Some(name) = conv.name.clone().filter(|n| !n.is_empty()) {
            l.on_event(EngineEvent::ChatInfo { chat_id: chat_id.clone(), name });
        }
        let is_group = chat_id.ends_with("@g.us");
        for hsm in conv.messages.iter() {
            if !hsm.message.is_set() {
                continue;
            }
            let wmi = hsm.message.clone().unwrap();
            if !wmi.key.is_set() || !wmi.message.is_set() {
                continue;
            }
            let key = wmi.key.clone().unwrap();
            let id = key.id.clone().unwrap_or_default();
            if id.is_empty() {
                continue;
            }
            let from_me = key.from_me.unwrap_or(false);
            let sender = if is_group {
                key.participant.clone().unwrap_or_default()
            } else if from_me {
                String::new()
            } else {
                chat_id.clone()
            };
            let inner = wmi.message.clone().unwrap();
            let id_for_poll = id.clone();
            if let Some(ev) = message_event(
                chat_id.clone(),
                sender,
                id,
                (wmi.message_timestamp.unwrap_or(0) as i64) * 1000,
                from_me,
                is_group,
                wmi.push_name.clone().unwrap_or_default(),
                &inner,
                true,
            ) {
                l.on_event(ev);
                if let Some(pi) = poll_info_event(&chat_id, &id_for_poll, &inner) {
                    l.on_event(pi);
                }
            }
        }
    }
}

fn quoted_label(q: &wa::Message) -> String {
    // A stacked set of photos / videos ("album"): WhatsApp quotes the album itself, e.g. "4 photos".
    if let Some(a) = q.album_message.as_option() {
        let (i, v) = (a.expected_image_count.unwrap_or(0), a.expected_video_count.unwrap_or(0));
        let plural = |n: u32, one: &str| if n == 1 { format!("{n} {one}") } else { format!("{n} {one}s") };
        return match (i, v) {
            (i, 0) => plural(i, "photo"),
            (0, v) => plural(v, "video"),
            (i, v) => format!("{} and {}", plural(i, "photo"), plural(v, "video")),
        };
    }
    if q.image_message.is_set() {
        "[Photo]".into()
    } else if q.video_message.is_set() {
        "[Video]".into()
    } else if q.document_message.is_set() {
        "[File]".into()
    } else {
        String::new()
    }
}

/// (quoted message id, quoted author, quoted text) when this message is a text reply.
/// The context info (reply, forwarded label, mentions) of whichever message type this is.
fn context_of(msg: &wa::Message) -> Option<&wa::ContextInfo> {
    macro_rules! ci {
        ($f:ident) => {
            if let Some(m) = msg.$f.as_option() {
                if let Some(c) = m.context_info.as_option() {
                    return Some(c);
                }
            }
        };
    }
    ci!(extended_text_message);
    ci!(image_message);
    ci!(video_message);
    ci!(audio_message);
    ci!(document_message);
    ci!(sticker_message);
    ci!(contact_message);
    ci!(location_message);
    None
}

fn extract_quote(msg: &wa::Message) -> (String, String, String) {
    let Some(ci) = context_of(msg) else {
        return Default::default();
    };
    let id = ci.stanza_id.clone().unwrap_or_default();
    if id.is_empty() {
        return Default::default();
    }
    let sender = ci.participant.clone().unwrap_or_default();
    let text = if ci.quoted_message.is_set() {
        let q = ci.quoted_message.clone().unwrap();
        q.text_content().map(str::to_string).unwrap_or_else(|| quoted_label(&q))
    } else {
        String::new()
    };
    (id, sender, text)
}

// ------------------------------------------------------------------ calls
// Media is exchanged with the app through bounded channels: the app pushes 16 kHz mono PCM16
// microphone frames (960 samples = 60 ms) and pulls speaker frames of the same size. Video is
// receive-only by design: the send source is a channel that never yields, so the camera stays off.

use whatsapp_rust::voip::{CallHandle, VideoFrame};
use whatsapp_rust::wacore::types::call::{CallAction, IncomingCall};

struct CallCtx {
    handle: CallHandle,
    mic_tx: async_channel::Sender<Vec<i16>>,
    spk_rx: async_channel::Receiver<Vec<i16>>,
    vid_rx: async_channel::Receiver<VideoFrame>,
    vsrc_rx: async_channel::Receiver<Vec<u8>>,
    vsink_tx: async_channel::Sender<VideoFrame>,
    /// Held open so the (never fed) camera source is not seen as a dead encoder.
    _vsrc_tx: async_channel::Sender<Vec<u8>>,
}

struct CallChannels {
    mic_tx: async_channel::Sender<Vec<i16>>,
    mic_rx: async_channel::Receiver<Vec<i16>>,
    spk_tx: async_channel::Sender<Vec<i16>>,
    spk_rx: async_channel::Receiver<Vec<i16>>,
    vsrc_tx: async_channel::Sender<Vec<u8>>,
    vsrc_rx: async_channel::Receiver<Vec<u8>>,
    vsink_tx: async_channel::Sender<VideoFrame>,
    vsink_rx: async_channel::Receiver<VideoFrame>,
}

fn new_call_channels() -> CallChannels {
    let (mic_tx, mic_rx) = async_channel::bounded(3);
    let (spk_tx, spk_rx) = async_channel::bounded(8);
    let (vsrc_tx, vsrc_rx) = async_channel::bounded(2);
    let (vsink_tx, vsink_rx) = async_channel::bounded(4);
    CallChannels { mic_tx, mic_rx, spk_tx, spk_rx, vsrc_tx, vsrc_rx, vsink_tx, vsink_rx }
}

fn active_calls() -> &'static Mutex<std::collections::HashMap<String, Arc<CallCtx>>> {
    static M: OnceLock<Mutex<std::collections::HashMap<String, Arc<CallCtx>>>> = OnceLock::new();
    M.get_or_init(Default::default)
}

fn ringing_calls() -> &'static Mutex<std::collections::HashMap<String, IncomingCall>> {
    static M: OnceLock<Mutex<std::collections::HashMap<String, IncomingCall>>> = OnceLock::new();
    M.get_or_init(Default::default)
}

fn call_ctx(call_id: &str) -> Result<Arc<CallCtx>, EngineError> {
    active_calls()
        .lock()
        .ok()
        .and_then(|m| m.get(call_id).cloned())
        .ok_or_else(|| EngineError::Invalid("No such active call".into()))
}

fn handle_incoming_call(l: &Arc<dyn EngineListener>, c: &IncomingCall) {
    match &c.action {
        CallAction::Offer { call_id, is_video, .. } => {
            if let Ok(mut m) = ringing_calls().lock() {
                m.insert(call_id.to_string(), c.clone());
            }
            l.on_event(EngineEvent::CallIncoming {
                call_id: call_id.to_string(),
                from: c.from.to_string(),
                is_video: *is_video,
                group_jid: c.group.as_ref().and_then(|g| g.group_jid.as_ref()).map(|j| j.to_string()).unwrap_or_default(),
                username: c.caller_username.clone().unwrap_or_default(),
            });
        }
        CallAction::Reject { call_id, .. } | CallAction::Terminate { call_id, .. } => {
            // Only matters for a call still ringing here; an active call ends through wait_ended().
            let was_ringing = ringing_calls().lock().ok().and_then(|mut m| m.remove(&call_id.to_string())).is_some();
            if was_ringing {
                l.on_event(EngineEvent::CallEnded { call_id: call_id.to_string(), reason: "caller_gave_up".into() });
            }
        }
        _ => {}
    }
}

fn register_call(listener: Arc<dyn EngineListener>, call_id: String, ctx: CallCtx) {
    let handle = ctx.handle.clone();
    if let Ok(mut m) = active_calls().lock() {
        m.insert(call_id.clone(), Arc::new(ctx));
    }
    // 0.8.0: the call's event queue has a single reader (`take_events`). Typed peer video transitions replace
    // guessing from arriving frames: they tell the app when the peer turns video on or off.
    listener.on_event(EngineEvent::CallStatus { call_id: call_id.clone(), text: "engine: call registered".into() });
    let events_taken = handle.take_events();
    if events_taken.is_none() {
        listener.on_event(EngineEvent::CallStatus { call_id: call_id.clone(), text: "engine: no event queue (already taken)".into() });
    }
    if let Some(mut events) = events_taken {
        let l = listener.clone();
        let cid = call_id.clone();
        runtime().spawn(async move {
            while let Ok(event) = events.recv().await {
                let mut text = format!("{event:?}");
                text.truncate(160);
                l.on_event(EngineEvent::CallStatus { call_id: cid.clone(), text });
                if matches!(event, whatsapp_rust::voip::CallEvent::PeerVideoStateChanged { .. }) {
                    let text = format!("{event:?}").to_lowercase();
                    let enabled = !(text.contains("off") || text.contains("disabled") || text.contains("stopped") || text.contains("paused"));
                    l.on_event(EngineEvent::CallPeerVideo { call_id: cid.clone(), enabled });
                }
            }
        });
    }
    runtime().spawn(async move {
        let ended = handle.wait_ended().await;
        listener.on_event(EngineEvent::CallStatus { call_id: call_id.clone(), text: "engine: wait_ended returned".into() });
        let mut reason = format!("{ended:?}");
        reason.truncate(160);
        // Make sure the other side stops ringing / reconnecting when this side is done with the call.
        let _ = handle.terminate().await;
        if let Ok(mut m) = active_calls().lock() {
            m.remove(&call_id);
        }
        listener.on_event(EngineEvent::CallEnded { call_id, reason });
    });
}

#[uniffi::export]
impl Engine {
    /// Places a 1:1 call and returns its id. With `video` the call starts as a video call whose camera is OFF.
    pub fn call_start(&self, peer: String, video: bool) -> Result<String, EngineError> {
        let jid: Jid = peer.parse().map_err(|e| EngineError::Invalid(format!("Invalid id: {e}")))?;
        let client = self.connected_client()?;
        let ch = new_call_channels();
        let listener = self.listener.clone();
        runtime().block_on(async move {
            let voip = client.voip();
            let b = voip.call(&jid).audio(ch.mic_rx.clone(), ch.spk_tx.clone());
            let b = if video { b.video(ch.vsrc_rx.clone(), ch.vsink_tx.clone()) } else { b };
            let handle = tokio::time::timeout(Duration::from_secs(40), b.start())
                .await
                .map_err(|_| EngineError::Internal("Call setup timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))?;
            let call_id = handle.call_id().to_string();
            let ctx = CallCtx {
                handle, mic_tx: ch.mic_tx, spk_rx: ch.spk_rx,
                vid_rx: ch.vsink_rx, vsrc_rx: ch.vsrc_rx, vsink_tx: ch.vsink_tx, _vsrc_tx: ch.vsrc_tx,
            };
            register_call(listener, call_id.clone(), ctx);
            Ok(call_id)
        })
    }

    /// Places a call to the current members of a group (group call).
    pub fn call_group(&self, group_jid: String, video: bool) -> Result<String, EngineError> {
        let jid: Jid = group_jid.parse().map_err(|e| EngineError::Invalid(format!("Invalid id: {e}")))?;
        let client = self.connected_client()?;
        let ch = new_call_channels();
        let listener = self.listener.clone();
        runtime().block_on(async move {
            // An ad-hoc group call rings the group's current members (not ourselves).
            let meta = tokio::time::timeout(Duration::from_secs(20), client.groups().fetch_metadata(&jid))
                .await
                .map_err(|_| EngineError::Internal("Group lookup timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))?;
            // The call API refuses a roster that contains the local user under ANY of its ids, compared without
            // device suffix: leave out our phone-number id and our anonymous (LID) id.
            let own_pn = client.pn().map(|j| j.to_non_ad());
            let own_lid = client.lid().map(|j| j.to_non_ad());
            let is_me = |j: &Jid| {
                let n = j.to_non_ad();
                own_pn.as_ref() == Some(&n) || own_lid.as_ref() == Some(&n)
            };
            let targets: Vec<Jid> = meta
                .participants
                .iter()
                .filter(|p| !is_me(&p.jid) && !p.phone_number.as_ref().map(|j| is_me(j)).unwrap_or(false))
                .map(|p| p.jid.clone())
                .collect();
            if targets.is_empty() {
                return Err(EngineError::Invalid("There is no one else in this group to call".into()));
            }
            let voip = client.voip();
            // Bound to the group, so the other members see the call as that group's.
            let b = voip.group_call(&targets).group(jid.clone()).audio(ch.mic_rx.clone(), ch.spk_tx.clone());
            let b = if video { b.video(ch.vsrc_rx.clone(), ch.vsink_tx.clone()) } else { b };
            let handle = tokio::time::timeout(Duration::from_secs(40), b.start())
                .await
                .map_err(|_| EngineError::Internal("Call setup timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))?;
            let call_id = handle.call_id().to_string();
            let ctx = CallCtx {
                handle, mic_tx: ch.mic_tx, spk_rx: ch.spk_rx,
                vid_rx: ch.vsink_rx, vsrc_rx: ch.vsrc_rx, vsink_tx: ch.vsink_tx, _vsrc_tx: ch.vsrc_tx,
            };
            register_call(listener, call_id.clone(), ctx);
            Ok(call_id)
        })
    }

    /// Answers a ringing call. `video` joins video (camera off); only valid when the offer was a video call.
    pub fn call_accept(&self, call_id: String, video: bool) -> Result<(), EngineError> {
        let incoming = ringing_calls()
            .lock()
            .ok()
            .and_then(|mut m| m.remove(&call_id))
            .ok_or_else(|| EngineError::Invalid("This call is no longer ringing".into()))?;
        let client = self.connected_client()?;
        let ch = new_call_channels();
        let listener = self.listener.clone();
        runtime().block_on(async move {
            let voip = client.voip();
            let b = voip.accept(&incoming).audio(ch.mic_rx.clone(), ch.spk_tx.clone());
            let b = if video { b.video(ch.vsrc_rx.clone(), ch.vsink_tx.clone()) } else { b };
            let handle = tokio::time::timeout(Duration::from_secs(40), b.start())
                .await
                .map_err(|_| EngineError::Internal("Call setup timed out".into()))?
                .map_err(|e| EngineError::Internal(error_chain(&e)))?;
            let ctx = CallCtx {
                handle, mic_tx: ch.mic_tx, spk_rx: ch.spk_rx,
                vid_rx: ch.vsink_rx, vsrc_rx: ch.vsrc_rx, vsink_tx: ch.vsink_tx, _vsrc_tx: ch.vsrc_tx,
            };
            register_call(listener, call_id, ctx);
            Ok(())
        })
    }

    /// Declines a ringing call on all devices.
    pub fn call_reject(&self, call_id: String) -> Result<(), EngineError> {
        let incoming = ringing_calls()
            .lock()
            .ok()
            .and_then(|mut m| m.remove(&call_id))
            .ok_or_else(|| EngineError::Invalid("This call is no longer ringing".into()))?;
        let client = self.connected_client()?;
        runtime().block_on(async move {
            client.voip().reject(&incoming).await.map_err(|e| EngineError::Internal(error_chain(&e)))
        })
    }

    /// Ends an active call and tells the peer.
    pub fn call_hangup(&self, call_id: String) -> Result<(), EngineError> {
        let ctx = call_ctx(&call_id)?;
        // `terminate()` reports how the call ended (a `CallTermination`), not a Result; the call is over either way.
        runtime().block_on(async move {
            let _ended = ctx.handle.terminate().await;
            Ok(())
        })
    }

    pub fn call_set_muted(&self, call_id: String, muted: bool) -> Result<(), EngineError> {
        let ctx = call_ctx(&call_id)?;
        runtime().block_on(async move {
            ctx.handle.set_muted(muted).await.map_err(|e| EngineError::Internal(error_chain(&e)))
        })
    }

    /// Switches an audio call to video. The camera stays off: only the peer's video is received.
    pub fn call_start_video(&self, call_id: String) -> Result<(), EngineError> {
        let ctx = call_ctx(&call_id)?;
        runtime().block_on(async move {
            ctx.handle
                .start_video(ctx.vsrc_rx.clone(), ctx.vsink_tx.clone())
                .await
                .map_err(|e| EngineError::Internal(error_chain(&e)))
        })
    }

    /// One 60 ms microphone frame (960 samples of 16 kHz mono PCM16). Dropped when the call is busy.
    /// Round trip to WhatsApp's server right now, in milliseconds (the library has no per-call media statistics).
    pub fn ping_ms(&self) -> Result<u32, EngineError> {
        let client = self.connected_client()?;
        runtime().block_on(async move {
            let started = std::time::Instant::now();
            let ping = whatsapp_rust::wacore::iq::keepalive::KeepaliveSpec::default();
            tokio::time::timeout(Duration::from_secs(5), client.execute(ping))
                .await
                .map_err(|_| EngineError::Internal("Ping timed out".into()))?
                .map_err(|e| EngineError::Internal(e.to_string()))?;
            Ok(started.elapsed().as_millis().min(u32::MAX as u128) as u32)
        })
    }

    pub fn call_push_mic(&self, call_id: String, pcm: Vec<i16>) {
        if let Ok(ctx) = call_ctx(&call_id) {
            let _ = ctx.mic_tx.try_send(pcm);
        }
    }

    /// Next speaker frame, or an empty vector after `timeout_ms` without audio.
    pub fn call_pull_audio(&self, call_id: String, timeout_ms: u32) -> Vec<i16> {
        let Ok(ctx) = call_ctx(&call_id) else { return Vec::new() };
        // The timeout must be created inside the runtime (an `async` block), not passed in as an argument.
        runtime()
            .block_on(async { tokio::time::timeout(Duration::from_millis(timeout_ms as u64), ctx.spk_rx.recv()).await })
            .ok()
            .and_then(|r| r.ok())
            .unwrap_or_default()
    }

    /// Next peer video access unit (H.264 Annex-B), or `None` after `timeout_ms`.
    pub fn call_pull_video(&self, call_id: String, timeout_ms: u32) -> Option<CallVideoFrame> {
        let ctx = call_ctx(&call_id).ok()?;
        let f = runtime()
            .block_on(async { tokio::time::timeout(Duration::from_millis(timeout_ms as u64), ctx.vid_rx.recv()).await })
            .ok()?
            .ok()?;
        Some(CallVideoFrame { data: f.data.to_vec(), keyframe: f.keyframe })
    }
}

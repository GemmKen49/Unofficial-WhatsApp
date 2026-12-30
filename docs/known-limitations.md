# Known limitations

- **Companion identity: Electron.** Pairing registers as an Electron (desktop-type) companion via
  `PairCodeOptions.platform_id`. Android companion types need server-side attestation upstream and are not used.
  The official app lists this device as a desktop/web-type device.
- **Unofficial client.** Account restrictions or bans are possible.
- **Rust adapter partly verified.** Dependencies compile; adapter fixed against compiler errors (Backend by value, Arc<Event>, PairingCode struct). Kotlin side never compiled.
  signatures (`Bot::builder`, `with_runtime`, `Event` variants, `SqliteStore`) may need small fixes.
- **Cargo features unverified:** `SqliteStore` / transport re-exports assumed to be in default features.
- **Android build of the Rust tree unverified** (bundled SQLite and TLS crypto need NDK clang).
- **No background service yet.** The connection lives only while the process lives (Milestone 2: foreground service).
- **Storage:** session DB is in app-private storage (`filesDir/wa/whatsapp.db`), not Keystore-wrapped yet.
  Backups are excluded via manifest rules.
- **Linked-device rules:** the primary phone (official WhatsApp, user 1) must connect at least about every 14 days.
- **GrapheneOS profiles:** unverified whether user 0 keeps its connection alive and posts notifications while user 1 is active.
- **SIMD disabled.** Upstream's `simd` feature needs nightly Rust, so it is turned off (slower binary parsing only).
  If the build still pulls `simd` through another crate, switch CI to `dtolnay/rust-toolchain@nightly`.
- Upstream requires Rust >= 1.94 (edition 2024); CI uses the latest stable.

## Milestone 2 notes
- **Unverified:** `.on_message(...)` and `.on_event(...)` are both registered on the bot builder; I assume they coexist
  (upstream uses an event bus with multiple handlers). If messages never arrive, this is the first suspect.
- **Text only.** Media, reactions, edits and other message kinds are ignored (no placeholder).
- **No history sync.** The chat list starts empty and fills from messages received while connected (plus messages
  sent from your phone). Use "+" to start a chat by number.
- **Names:** contact names are WhatsApp push names seen on incoming messages; groups are titled "Group".
- **No delivery/read receipts.** Sent messages show a time once the server accepted them.
- **Chats are stored unencrypted** in app-private storage (Room), like the session DB.
- **Background:** foreground service (`specialUse`), boot start, reconnect on network change. Battery-optimization
  exemption is requested from Settings. Behaviour while GrapheneOS user 1 is active is untested.
- Sending to `@lid` chats and to phone-number chats created via "+" is untested.
- Failed sends show "failed to send"; there is no retry button yet.

## Milestone 3 notes
- **Signing:** builds are now signed with the fixed key in `signing/classic.p12`, so updates install over each other.
  The first install of this version needs one uninstall of the old (randomly signed) build. Keep the repo private.
- **Unverified API details:** media builders, `download_from_params_to_writer`, `mark_as_read` and the
  `Event::Receipt` shape come from the 0.7.0 docs; `Client::upload(data, MediaType)` and the `MediaType` variant names
  (Image/Video/Document) were not confirmed. View-once detection uses proto field names that may need adjusting.
- **Media:** images, videos and documents only (no audio/voice notes, stickers, GIF special-casing).
  Uploads are read into memory: 64 MB limit. Received media is downloaded on tap, not automatically.
  Images show inline; videos/documents open in an external app via a FileProvider.
- **View-once** messages are shown as a placeholder and never downloaded.
- **Pickers:** the system photo picker and document picker are used; no storage/media permissions are requested.
- **Share target:** the app appears in the share sheet for files and text. Choose a chat, confirm, send.
- **Read receipts:** sent for incoming messages only while the chat is on screen and the app is visible
  (toggle in Settings). Ticks: one = sent, two = delivered, two (blue) = read. Receipts are matched by message id.
- **Contacts:** local names only (long-press a chat, or the chat menu): rename, hide (comes back on a new message),
  delete (local only). Nothing is written to the address book or to WhatsApp.
- Room database was migrated from version 1 to 2 (adds columns; existing chats are kept).

## Milestone 4 notes
- **Read ticks** use a fixed blue (#34B7F1), not the theme colour. Sent/delivered ticks stay grey.
- **Animation:** conversations slide in/out horizontally (170 ms). Android's swipe-back gesture is enabled via
  `enableOnBackInvokedCallback`; on Android 13+ you may need "Predictive back animations" in developer options.
- **Statuses:** status@broadcast messages are ignored for now (they used to show up as a chat called "status";
  that chat is removed on start). Viewing/replying to statuses is planned for the next milestone.
- **Groups:** the real group name is fetched once via `groups().get_metadata` when the first message of a group arrives
  (placeholder "Group" until then). Sender names come from push names. No group admin features, no participant list UI.
- **Replies:** text replies quote the original text (media quotes as "[Photo]" / "[Video]" / "[File]"). Quoting our own
  messages omits the author id (own JID is not known to the app). Incoming replies to media are not parsed.
- **Delete for everyone** works for own sent messages (revoke). Deletions by other people are not applied yet.
- **Forward** reuses the "Share to…" chooser (media must be downloaded first). Superseded in M6: forwards now carry the "Forwarded" label.
- **Retry:** tap a failed message. **Auto-download:** received photos up to 8 MB (Settings switch).
- **Unverified API details:** `RevokeType` import path, `ExtendedTextMessage` / `ContextInfo` field shapes,
  `groups().get_metadata`, and `buffa` 0.9.1 matching upstream.
- Room database migrated 2 -> 3 (reply columns).

## Milestone 5 notes
- **Gestures:** swipe a message right = reply, left = forward. Long-press starts multi-select; tap to add more.
  Selection actions: reply (one message), forward, copy, delete (for me / for everyone if all are yours).
  Forwarding several messages sends their texts as one draft and media as an attachment batch.
- **Voice notes:** recorded in the app as ogg/opus (MediaRecorder), 5 minute limit, tap mic -> Send/Cancel.
  The microphone permission is checked and requested on every recording, never remembered, so GrapheneOS
  "Ask every time" works. Recording stops if the app goes to the background (the note is kept as "Voice note ... Send/Discard").
  No waveform is sent. Received voice notes (<= 4 MB) are downloaded automatically and played with MediaPlayer.
- **Audio files** picked from the file picker are sent as plain audio messages (not voice notes).
- **Statuses:** stored for 24 h, shown from a "Status updates" row at the top of Chats. Image, video and text statuses
  are viewable (auto-advance 5 s, tap zones). Replying sends a quoted message to the poster's chat with
  `remote_jid = status@broadcast`; whether WhatsApp renders it as a status reply is UNVERIFIED. Viewing sends a "viewed"
  receipt only if read receipts are enabled. You cannot post statuses.
- **History sync:** the initial/recent history WhatsApp sends to new linked devices is imported (text and media messages,
  flagged historical: no notifications, no read receipts, no unread badges). Chat names and contact push names from it
  are stored and used for titles. What WhatsApp sends is limited and arrives in chunks right after linking or reconnecting.
- **Unverified API details:** `LazyHistorySync::get()` shape, `Conversation.name`, `HistorySync.pushnames`,
  `WebMessageInfo.push_name`, `MediaType::Audio`, `ContextInfo.remote_jid`.
- Room database migrated 3 -> 4 (voice/duration/reply-chat columns, contacts table).

## Milestone 6 notes
- **Statuses:** the "Status updates" row is replaced by a horizontal strip of contacts at the top of Chats (ring = unseen,
  unseen first, then newest). Tapping one opens the same status viewer as before; the separate status list screen was removed.
- **Communities tab (browse only):** lists the communities this account is in (`community().get_participating`);
  tapping one expands its groups (`community().get_subgroups`: announcement group, general chat, others). Tapping a group
  opens its conversation (a hidden local chat row is created if needed, it shows in Chats once a message arrives or is sent).
  Needs a connection; the list is fetched when the tab is first opened and on the refresh button, and is not stored.
  Groups you have not joined appear in the list but their conversation stays empty (no join/leave/member UI), and
  announcement groups only accept messages from admins. UNVERIFIED: the MEX query behind `get_subgroups` against the live server.
- **Media viewer:** tapping a downloaded photo/video opens a full-screen viewer that pages through all downloaded
  photos/videos of that chat. Photos: pinch / double-tap zoom, tap toggles the top bar. Videos: Media3 ExoPlayer
  (new dependencies `media3-exoplayer`, `media3-ui` 1.5.1), only the visible page plays, paused when the app goes to the background.
  **Save** copies the file to Pictures/WhatsApp Classic or Movies/WhatsApp Classic through MediaStore (no permission needed).
  **Open with** shows the system chooser. Documents still open directly in another app. The status viewer keeps its own VideoView.
- **Unverified API details:** `Community::get_participating` / `get_subgroups` field names (`subject`, `participant_count`,
  `is_default_sub_group`, `is_general_chat`), PlayerView with the DeviceDefault theme, pager vs. zoom gesture hand-off.
- **Forwarding:** pick a chat in "Share to…" and every selected message is sent right away, each as its own message with the
  "Forwarded" label (`ContextInfo.is_forwarded` + `forwarding_score = 1`); our own copy shows "↪ Forwarded". Media is
  re-uploaded (not reused); a media message keeps its caption; voice notes stay voice notes (without waveform). Items that
  cannot be forwarded (not downloaded, deleted, view-once) are skipped with a toast. Share-ins from other apps still land in a
  draft / attachment dialog. Incoming "Forwarded" labels are not parsed. UNVERIFIED: `ContextInfo` field names and types.
- **Deleted for everyone (incoming):** the engine now emits `MessageRevoked` for a protocol REVOKE message; the message becomes
  "This message was deleted", its media files are removed and the chat preview is refreshed. Status updates deleted by the
  poster disappear from the strip/viewer. UNVERIFIED: that upstream 0.7.0 delivers revoke protocol messages to `on_message`
  (and that group/ephemeral-wrapped revokes are not hidden inside another wrapper). A notification that is already showing is not withdrawn.
- **Status video:** the status viewer now plays video with Media3 (no controls, advances at the end or on error, pauses while
  you type a reply or the app is in the background). Fixes consecutive video statuses replaying the first one's player. The player view is inflated from `status_player_view.xml` with a TextureView surface, because a SurfaceView showed a blank picture (audio only) when the video finished downloading while the status was already open. UNVERIFIED on a device.
- Room database migrated 2 -> 3 (reply columns).

## Milestone 5 notes
- **Gestures:** swipe a message right = reply, left = forward. Long-press starts multi-select; tap to add more.
  Selection actions: reply (one message), forward, copy, delete (for me / for everyone if all are yours).
  Forwarding several messages sends their texts as one draft and media as an attachment batch.
- **Voice notes:** recorded in the app as ogg/opus (MediaRecorder), 5 minute limit, tap mic -> Send/Cancel.
  The microphone permission is checked and requested on every recording, never remembered, so GrapheneOS
  "Ask every time" works. Recording stops if the app goes to the background (the note is kept as "Voice note ... Send/Discard").
  No waveform is sent. Received voice notes (<= 4 MB) are downloaded automatically and played with MediaPlayer.
- **Audio files** picked from the file picker are sent as plain audio messages (not voice notes).
- **Statuses:** stored for 24 h, shown from a "Status updates" row at the top of Chats. Image, video and text statuses
  are viewable (auto-advance 5 s, tap zones). Replying sends a quoted message to the poster's chat with
  `remote_jid = status@broadcast`; whether WhatsApp renders it as a status reply is UNVERIFIED. Viewing sends a "viewed"
  receipt only if read receipts are enabled. You cannot post statuses.
- **History sync:** the initial/recent history WhatsApp sends to new linked devices is imported (text and media messages,
  flagged historical: no notifications, no read receipts, no unread badges). Chat names and contact push names from it
  are stored and used for titles. What WhatsApp sends is limited and arrives in chunks right after linking or reconnecting.
- **Unverified API details:** `LazyHistorySync::get()` shape, `Conversation.name`, `HistorySync.pushnames`,
  `WebMessageInfo.push_name`, `MediaType::Audio`, `ContextInfo.remote_jid`.
- Room database migrated 3 -> 4 (voice/duration/reply-chat columns, contacts table).

## Milestone 6 notes
- **Statuses:** the "Status updates" row is replaced by a horizontal strip of contacts at the top of Chats (ring = unseen,
  unseen first, then newest). Tapping one opens the same status viewer as before; the separate status list screen was removed.
- **Communities tab (browse only):** lists the communities this account is in (`community().get_participating`);
  tapping one expands its groups (`community().get_subgroups`: announcement group, general chat, others). Tapping a group
  opens its conversation (a hidden local chat row is created if needed, it shows in Chats once a message arrives or is sent).
  Needs a connection; the list is fetched when the tab is first opened and on the refresh button, and is not stored.
  Groups you have not joined appear in the list but their conversation stays empty (no join/leave/member UI), and
  announcement groups only accept messages from admins. UNVERIFIED: the MEX query behind `get_subgroups` against the live server.
- **Media viewer:** tapping a downloaded photo/video opens a full-screen viewer that pages through all downloaded
  photos/videos of that chat. Photos: pinch / double-tap zoom, tap toggles the top bar. Videos: Media3 ExoPlayer
  (new dependencies `media3-exoplayer`, `media3-ui` 1.5.1), only the visible page plays, paused when the app goes to the background.
  **Save** copies the file to Pictures/WhatsApp Classic or Movies/WhatsApp Classic through MediaStore (no permission needed).
  **Open with** shows the system chooser. Documents still open directly in another app. The status viewer keeps its own VideoView.
- **Unverified API details:** `Community::get_participating` / `get_subgroups` field names (`subject`, `participant_count`,
  `is_default_sub_group`, `is_general_chat`), PlayerView with the DeviceDefault theme, pager vs. zoom gesture hand-off.
- **Forward label:** forwarded text and media are sent with `ContextInfo.is_forwarded` + `forwarding_score = 1`, so
  WhatsApp shows "Forwarded". Our own forwarded messages show "↪ Forwarded" in the bubble. Still the "Share to…" chooser (one
  chat at a time); media is re-uploaded, not reused; several selected texts are joined into one forwarded message;
  editing the forwarded text before sending turns it into a normal message. Incoming "Forwarded" labels are not parsed.
  UNVERIFIED: `ContextInfo.is_forwarded` / `forwarding_score` field names and types.
- Room database migrated 4 -> 5 (`forwarded` column).
- Version 0.6.0 (versionCode 6).
- **Audio mimetype:** picked .ogg/.opus/.oga files are relabelled `audio/ogg; codecs=opus` before sending (official WhatsApp
  expects that exact string). UNVERIFIED as the cause of picked Ogg/Opus files not arriving. Recorded voice notes are now
  encoded with `MediaCodec` (Opus, 16 kHz mono, 24 kbit/s) and written into Ogg pages by our own muxer (`OggOpusRecorder`)
  with a 64-value waveform, replacing `MediaRecorder`. The muxing logic was checked off-device (ported to Python, accepted by
  ffprobe/ffmpeg, CRCs match ffmpeg-made pages); the Android encoder/AudioRecord side is UNVERIFIED on a device, as is
  whether official WhatsApp now accepts the notes.
- **Auto-scroll:** a new message scrolls the conversation to the newest one only when you were already at the bottom or sent it
  yourself; while you read older messages the list stays put (no "new messages" button yet). Re-keyed pending messages
  (send acknowledgement) do not count as new. UNVERIFIED on a device.
- **Unread indicators:** chat rows with unread messages get a green count badge, a green time and a bold title. Opening a chat
  with unread messages shows an "N unread messages" divider above the first one (it stays until you leave the chat); with 6 or
  more unread the chat opens at the divider instead of the bottom. UNVERIFIED on a device (scroll offset heuristic).
- **Channels (inside the Communities tab):** channel posts already arrive as ordinary incoming messages (`...@newsletter` chats), so
  the collapsible "Channels" slot is built from those stored chats: live, saved on the device, no connection needed. Channels no
  longer appear in the Chats tab (and not in the "Share to…" chooser). The slot jumps to the top of the tab while any channel has
  unread posts (the normal unread counter) and sits at the bottom otherwise. Tapping a card opens the channel's posts as cards, newest
  first; opening clears the unread count locally and sends no read receipts. Photo/video posts show their thumbnail, tap to download and
  open in the media viewer (UNVERIFIED: channel media is unencrypted, so the normal download may fail with an error toast).
  Limits: only posts received while the app was running (nothing is fetched from the server); channels with no received post yet appear
  only if the server list could be read (names/empty channels come from it); no follow/unfollow/mute; notifications for channel posts
  are unchanged.
- **Channel/community error text:** engine errors for these calls now include the underlying cause (e.g. "IQ request failed: ..."),
  because upstream's `MexError::Request` alone only prints "IQ request failed".
- **Channel list workaround:** upstream 0.7.0 `list_subscribed()` is rejected by the server (MEX 400 Bad Request, upstream issue
  oxidezap/whatsapp-rust#1372: the request must carry `fetch_wamo_sub` and `fetch_status_metadata` as `false`). `Engine::list_channels`
  therefore sends that persisted query itself (`MexRequest` + `fetch_all_newsletters_metadata` NAME/DOC_ID) and parses the JSON
  (`xwa2_newsletter_subscribed[].id / thread_metadata.{name,description,subscribers_count,verification}`). Remove it once upstream is
  bumped past the fix. UNVERIFIED: compile (`features::MexRequest` path, `MexResponse.data` type) and the JSON key names.
- **Communities load timing:** the list is only requested while the app reports "Connected" and is requested again automatically when
  the connection comes up. The refresh button forces a reload.
- **Offline copy of the Communities tab:** communities and the groups of every community you expanded are saved in
  `files/communities-cache.json` (written after each successful fetch, removed on "unlink"). The tab shows the saved copy immediately
  ("Showing saved data"), refreshes it once per session when connected, and a failed refresh never replaces it with an error. Groups of
  communities you never expanded are not saved (expanding one offline shows "Not connected" + Retry); opening a saved group chat works
  offline (messages are local).
- **Open problem:** server requests (communities list, channel list) have been reported as "not connected" even while Chats shows
  Connected. Channels no longer depend on them; communities still do (with the saved copy as fallback). Needs the exact error text.

## Milestone 7 notes
- **Channel media download:** channel (newsletter) media has no media key, so the download now uses upstream's plaintext path
  (`DownloadParams` with `media_key = None`, `file_enc_sha256 = None`; only the SHA-256 of the file is checked). Encrypted media is unchanged.
  UNVERIFIED on a device: that the CDN path works for channel media and that channel messages carry `file_sha256`.
- **Profile (Settings > Profile):** edit display name (max 25), About (max 139) and profile picture (picked image, EXIF-rotated, centre-cropped
  to 640x640 JPEG; Remove deletes it). Uses upstream `profile().set_push_name / set_status_text / set_profile_picture / remove_profile_picture`.
  The current server values are not read back: the screen shows what was last set here (name/About in settings, picture in `files/profile.jpg`);
  all of it is cleared on unlink. Needs a connection. UNVERIFIED: engine code compiles; error text comes from `ProfileError` via `error_chain`.
- **Contacts (Settings > Contacts, and "Contacts" in New chat):** the app's own address book (name + number) in a new `saved_contacts` table
  (database v6, migration 5->6). Saving a contact names the existing chat with that number (as a local rename, so a hand rename later wins);
  chats created later (new chat, first incoming message) start with the contact name; deleting removes the name again. Tap a contact to open its
  chat. Numbers are matched as phone-number chat ids: a chat that WhatsApp addresses by a privacy id (`@lid`) will not pick up the name.
  Names are not applied to message senders inside group chats. No import from the phone's contacts.
- **Calls:** not part of this milestone (planned as their own milestone; upstream 0.7.0 has signalling and an optional native audio codec).

## M8 (0.8.0) notes

- **Unverified upstream API use (0.7.0):** `Client::pn()` (own id; if it does not compile it may be `get_pn().await`),
  `client.contacts().get_profile_picture(&Jid, preview)` and `get_user_info(&[Jid])` (`UserInfo.status` = About).
- **Avatars:** thumbnails are cached in `files/avatars/` and re-checked once a day; the picture is downloaded by the app
  (plain HTTPS `HttpURLConnection`, not through the engine). Hidden pictures show the initial. Channel pictures use the
  same IQ and may simply not exist for newsletter ids (initial shown, retried every 24 h).
- **Own profile:** photo and About are read from the account; the display name cannot be read back, it shows what was
  last set in this app.
- **Contact info:** "Edit" changes only the local address book. Contacts addressed by `@lid` show no phone number and
  cannot be edited (no number to save).
- **Channel notifications:** use the separate low-importance notification channel "Channels" (no sound/heads-up); tapping
  one opens the channel screen. The channel's importance can be changed by the user in Android settings.

## M9 (0.9.0) notes (DB version 7)

- **UNVERIFIED upstream/engine pieces (could not compile here):** `Event::ChatPresence` is read through its `Debug`
  text (no field names needed; if the typing indicator never shows, this is the place); `MESSAGE_EDIT` enum name,
  `ExtendedTextMessage` preview fields, `whatsapp_rust::features::{GroupDescription, GroupSubject}` import path,
  group calls (`add/remove/promote/demote_participants`, `set_announce`, `set_locked`, `get_invite_link`).
- **Typing:** the server only sends typing updates while this device counts as online.
- **Reactions / edits:** edits only for your own plain text messages (no replies/forwards) within 15 minutes.
- **Link previews:** sent previews are fetched by this phone (https only, title + description, no thumbnail), which
  contacts the linked site from your IP. Received previews show title + description only.
- **Mute / in-chat search / message info:** local to this device. Message info shows sent/delivered/read times of the
  first recipient only.
- **Usernames and numbers of others:** only known from group member lists (opened conversations of groups or the group
  screen); the server hides numbers of contacts that use anonymous ids elsewhere.
- **Channel pictures:** taken from the channel list response if it carries one (guessed field names `preview` /
  `picture` with `direct_path`); the list query may not request them.
- **Group admin:** the screen offers admin tools when this account looks like an admin (or cannot be found in the
  list); the server decides.

## M10 notes

- **Adding a contact merges chats:** saving a contact (from "Add contact" in chat actions, or Edit in Contact info)
  moves the messages of the person's anonymous-id (@lid) chat into the chat of the saved number and remembers the
  link (`chat_alias` preferences), so later messages from that id land in the same chat. Also done automatically
  when a number was learned for the id from a group member list. Read receipts for merged messages are sent to the
  number's chat id; UNVERIFIED that the server maps them back. Deleting the contact does not split the chat again.
- **Rename:** for saved contacts it renames the contact too; chats that are not contacts offer "Add contact" instead
  (groups keep "Rename").
- **Message menu:** long-press shows reactions above and options below the message (options move above when there is
  no room below). "Select" enters multi-select; while selecting, long-press toggles as before. Window bounds of the
  popup assume it can fill the whole window (UNVERIFIED on device for the status bar offset).

## M11 notes

- **Navigation:** bottom bar is Chats | Communities | Profile. Settings opens from the gear in the Chats top bar and
  holds "Hidden chats". Contacts stays a button in the Chats top bar.
- **Message rows:** the whole row (not only the bubble) is the touch target for tap / long-press. Reactions show as a
  small pill overlapping the bubble's bottom corner (up to three emojis + total).
- **Channel reactions:** counts come from `client.newsletter().get_messages(jid, 50, None)` (UNVERIFIED field names
  `message_id`, `reactions[].code/count`), refreshed on opening a channel and every 30 s while it is open. They are
  matched to stored posts by message id (UNVERIFIED that the id of a live post equals the history's `message_id`; if
  no pill ever appears, that is the first suspect). Only the latest 50 posts are checked; live push updates
  (`subscribe_live_updates`) and reacting to channel posts are not implemented.

## M12 notes (DB version 8)

- **Channel reactions:** refreshed every 60 s while a channel is open. A small status line under the channel title shows
  what the last refresh found ("N posts from server, M with counts, K matched", plus one server and one stored message
  id). This is a debugging aid: if K is 0 while N > 0 the ids/times of live posts do not match the history. Remove it
  once reactions show up. Posts are matched by message id, then by timestamp (same second).
- **Reacting / forwarding channel posts** look the post up among the latest 50 posts (the server addresses reactions and
  attribution by its own post id), so older posts cannot be reacted to or attributed.
- **Forwarded channel posts** carry `forwarded_newsletter_message_info` (channel id, name, post id when found), which is
  how WhatsApp shows "Forwarded from <channel>"; the link back to the post needs the post id. UNVERIFIED: proto field
  names, and how the official clients display it. Channel posts are forwarded as plain text/media (no channel card).
- **Docks:** the reaction dock and options stay inside the message list. If the message is too tall for the normal
  layout, both sit just above the typing bar.

## M13 notes

- **Channel reactions timed out** ("Request timed out" after 20 s): the history request now waits up to 70 s (the library's own limit is 75 s) and asks for the latest 30 posts instead of 50 (smaller reply). The status line now also shows how long the request took. If it still times out, the server is not answering that request for this device and another source for the counts is needed.
- **Channel post docks** now open at the height of the finger (fixed width, centred on the touch point, inside the list), also when pressing on the media of a post.

## M14 notes (status viewer)

- **No timer:** a status stays until you tap Next; videos/voice statuses stay on their last frame when they end.
- **Start / queue:** opens on the oldest unread status of the person (else their oldest). Next past the last status goes
  to the next person with unread statuses (strip order, fixed when the viewer opens), then the viewer closes.
  Previous does not go back to the earlier person.
- **Reply bar** is hidden until you swipe up (swipe down hides it); only for other people's statuses.
- **Text:** at most three lines, below the media for captions (the media is not covered); tap the text or swipe up
  to read it all over the media (swipe down or tap to close). Text-only statuses are capped at three lines too.
- **Duration** of videos and voice statuses is shown top right when the status carries it. Voice statuses (kind
  "audio") are handled like videos without a picture; UNVERIFIED that the engine delivers them with that kind.

## M15 notes

- **Links:** every `https://` link in chats and channel posts is blue and tappable, `http://` red; a tap always asks
  "You're going to open this link: … Are you sure to proceed? [Back] [Proceed]". Links are never previewed: nothing is
  fetched and no preview data is sent any more (received previews are ignored). Statuses are not linkified.
- **Channel reactions:** the history request (`newsletter().get_messages`) did not answer within 20 s and, once, the
  connection was reported as lost while it waited ("client is not connected" is the library's error for a dropped
  connection). After a failed refresh the next try is after five minutes instead of one. Upstream 0.7.0 also offers
  `subscribe_live_updates` (reaction counts pushed by the server) as an alternative, not used yet.
- **Usernames:** upstream 0.7.0 has no way to look someone up by username (contacts feature: existence check by
  number, user info, pictures only); usernames are only visible for members of groups. Adding contacts by username is
  therefore not possible with the current library.
- **View-once:** incoming view-once photos/videos (wrapper `view_once_message(_v2)` or the `view_once` flag) are detected
  and shown as "View once message – open it on your phone"; their media is deliberately never downloaded, as official
  linked devices cannot open them either.
- **Status viewer:** the white bar of the current status fills with the playback position of videos / voice statuses
  (photos and text show full), "elapsed / total" is shown top right, and a replay button appears in the middle when a
  video / voice status has ended.
- **Chat list:** tapping a chat's picture opens Contact info (groups: Group info).

## M16 notes (DB version 9)

- **Polls** (verified against whatsapp-rust 0.7.0 `Polls`): create from the "+" menu in group chats (question, 2–12
  distinct options, single or multiple answers), vote by tapping an option, results shown as bars with counts. Polls
  from others show up with options and counts once their options/secret arrive (live messages; history-synced polls
  have no secret, so they cannot be voted on or counted). Counts = decrypted votes of other people plus our own
  choice made on this device; a vote made on your phone appears as a normal voter. Quiz polls are shown as normal
  polls. Votes are stored (latest per voter) in table `poll_votes`.
- **Live channel reactions:** `subscribe_live_updates` is called while a channel is open and renewed before it ends.
  The pushed event is read through its Debug text (no field names needed) and matched to posts by the server's post
  id, which is read from the message info of posts received live (older posts have none). Both are UNVERIFIED; two
  status lines under the channel title show what happened (subscription result, last pushed update).
- **Status viewer:** the swipe-up gesture now covers the whole screen (also over the caption/status text).

## M17 notes: why channel reactions did not work

- **Root cause (found by comparing with Baileys and whatsmeow):** upstream 0.7.0 `newsletter().get_messages` sends its
  history request to the channel's own address with `<messages count="N"/>`. WhatsApp Web, Baileys and whatsmeow send
  it to the server (`s.whatsapp.net`) with `<messages type="jid" jid="<channel>" count="N"/>`. The server never answers
  the upstream shape, hence the 20 s timeouts and, after longer waits, the dropped connection ("client is not
  connected"). Reactions were never the problem; the request was.
- **Fix:** the engine now sends the correctly addressed request itself (`channel_history`, through the library's public
  `send_iq`; new direct dependency `wacore-binary =0.7.0`, same version as upstream) and reads `server_id`, `id`, time
  and `<reactions>` from the answer. The same helper serves reacting to a post and forwarding with attribution.
- **Server ids:** every matched post now remembers the server's id, which is what live (pushed) reaction counts refer
  to. `subscribe_live_updates` (renewed while a channel is open) was already built like Baileys' request.
- The two status lines under the channel title stay for now (live subscription result, last history refresh).

## M18 notes

- **Build fix:** `wacore-binary` is now a direct dependency with `default-features = false` (its default `simd`
  feature needs nightly Rust; upstream disables it too).
- **Community groups error** ("MEX fatal error, query=WAWebMexFetchAllSubgroupsJobQuery, code=400"): the server rejects
  upstream's GraphQL query for subgroups. The engine now falls back to the groups this account is in that are linked to
  the community (`groups().get_participating()` filtered by parent). Unjoined subgroups are not listed in that case,
  and member counts come from the member lists. UNVERIFIED: that `get_participating` exists on `Groups` with this
  signature and that the groups' `parent_group_jid` is filled.
- **Channels on the Communities tab:** now a collapsible row of cards pinned at the bottom (open by default). Each
  card: avatar, name, picture of the newest post (else its first lines of text). Cards with new posts are tinted and
  show the unread count.

## M19 notes

- **Hidden messages:** the phone can send a "placeholder" instead of the real content (this is how view-once media and
  restricted chats reach linked devices). Such messages now appear as "Hidden from linked devices…" and the chat shows
  a warning strip. UNVERIFIED: that restricted chats use the same placeholder (the app cannot tell the two apart).
- **Stickers:** received stickers are shown without a bubble and auto-downloaded like photos (limit applies). "My
  stickers" (attach menu → Sticker) are WebP files kept only in the app's files/stickers; made from any picture (fitted
  into 512x512, lossless WebP, lossy when above 100 KB); hold to delete. Long-press a received sticker: "Save to my
  stickers" / "Download" (Pictures/WhatsApp Classic). Sticker sending builds the message by hand
  (`StickerMessage`, uploaded like an image): UNVERIFIED that the recipients accept it. No animated stickers.
- **Reactions:** more emojis through the "+" in the reaction dock; tapping the reaction pill (or "Reactions" in the
  long-press menu) lists who reacted with what (counts only on channel posts).
- **Member tags** (the new per-group labels) are NOT available: upstream 0.7.0's group member data has no label field,
  so they cannot be read or set with this library version.
- **Group info:** owner first, then admins, then members; ten shown until "Show all". Community info reuses the group
  screen (a community is a group), opened by tapping the community's picture. Channel info shows what the channel list
  provides (name, verified, followers, description, latest post). Tapping a profile picture opens it full screen.
- **Pull down to refresh** on Chats (reconnect check + channel list) and Communities; the Communities refresh button is
  gone. Status viewer: no tap-to-expand; swipe up expands/reply bar, swipe down closes; text-only statuses are never
  truncated (scroll if long).

## M20 notes (status viewer)

- Swipes are now watched in the touch event's first pass without consuming them, so swipe-up works on text-only
  statuses (their text can scroll when long). Swipe up = reply bar + full caption, swipe down = hide both (a swipe down
  inside the expanded caption does not close it while that text is scrolled down).
- Taps do nothing while the caption is expanded or the reply bar is open; only swipes close them.
- Links in statuses (text, captions, expanded text) are blue (https) / red (http) and ask for confirmation first.

## M21 notes

- **Status viewer taps:** previous/next only fire on a proper tap (one finger, released within the long-press time,
  moved less than the touch slop). A swipe, a hold or a two-finger touch never navigates (the old detector also counted a
  short drag that ended inside the view as a tap).
- **Polls / view-once / quotes:** these are now read from the message *under* its wrappers (ephemeral, device-sent, view-once
  v1/v2/v2-extension, edited, document-with-caption, poll v4 envelope). Before, a poll or one-time media inside a chat
  with disappearing messages (or one of the extension wrappers) produced no message at all. View-once media is still only
  a placeholder and is never downloaded. Poll options are now also sent for history-sync polls. Messages dropped by the
  old code are not recovered; a poll stored without options stays that way.
- **Contact info:** business accounts show description, category, address, email, links and opening hours
  (`get_business_profile`; unverified against a live business account). Phone, username, address, email and links copy on tap.
- **Privacy settings:** Last seen, Profile photo, About, Groups (Everyone / My contacts / Nobody). "My contacts except..."
  is shown but cannot be edited. These are account-wide server settings. Not included: Online, Calls, Messages, Status
  audience lists, Blocked contacts.
- **Notifications / display:** "Show message text" switch (off = "New message"), link to the system notification
  channel settings, font size (0.85x - 1.3x on top of the system size) and light/dark/system theme.
- **Storage:** message counts and downloaded media size (files + thumbnails) per chat, group, community group and channel.
  Community groups are recognised only for communities opened in the Communities tab (cached list). Sizes are computed
  on opening the screen; nothing can be cleared from there yet.
- **Usernames:** shown in Contact info and group member lists (already), copy on tap, and the Chats search also matches
  `@username`. Usernames are only known for people seen in a group member list; there is no username lookup and no
  way to set your own username (upstream has neither).

## Upstream upgrade 0.7.0 -> 0.8.0 (ported by compiler feedback, round 2)

Pinned `whatsapp-rust =0.8.0` (Rust >= 1.95). The sibling crates and `buffa` are no longer declared; use
`whatsapp_rust::{protobuf, wacore_binary, transport, http}`. Round 1 was blind; round 2 fixed the first compiler output:

- `#[non_exhaustive]` structs (messages, `ContextInfo`, media options, ...) are built with the `mk(|v: &mut T| { ... })` helper.
- `CompactString` ids converted to `String`; `MessageId` via `.to_string()`; `edit_message_raw(.., Default::default())` (EditOptions);
  `DownloadParams::encrypted(..)` now returns a `Result`; group `subject` is an `Option<String>`.
- **Temporarily disabled** (return an "is not ported to whatsapp-rust 0.8.0 yet" error) because the new signatures are unknown:
  poll voting (`polls().vote(&PollRef, ..)`), channel reactions (`newsletter().send_reaction(&NewsletterMessageRef, ..)`),
  the channel list (`MexRequest::new_raw(MexDoc, ..)`) and channel (plaintext) media download (private `DownloadParams`).
- Guessed: `MessageSecret::as_bytes()` (poll creation), `GroupOverview` field names (`id`, `subject`, `parent_group_jid`,
  `is_default_sub_group`, `is_general_chat`, `participant_count`), `ProfilePictureLookup::Found(p)`,
  `download_to_writer(&params, file, DownloadLimits::default())`, `SqliteStore::open`.
- `Client::disconnect` is gone: `stop()` now only drops the client handle and aborts the task.
- Existing accounts: 0.8.0 reads the old Signal records and migrates the SQLite schema on open; back up `files/` first.

## M22 notes (calls, Calls tab, business polish) - written without a compiler

**What it does**
- *Calls tab* is the leftmost tab: a log of calls this device placed or saw, a number field (your installed keyboard,
  never focused automatically), Voice/Video buttons, and Call/Video per row. The log is local only: calls handled by
  your phone are not synced to linked devices. Calls also start from the call icon in a chat (voice/video, group
  call in groups) and from Contact info.
- *Receiving*: a high-priority notification with Answer / Decline and a full-screen intent over the lock screen
  (needs the "full screen notifications" permission on some ROMs). Ringtone and vibration play from the app.
  A second call while busy is declined and logged as missed.
- *Audio*: AudioRecord (VOICE_COMMUNICATION) and AudioTrack at 16 kHz mono, 60 ms frames, through bounded channels in
  the Rust engine (pure-Rust MLOW codec, feature `voip-mlow`, no libopus). A call counts as connected when the first
  peer audio frame arrives; the engine gives no "ringing" signal, so an outgoing call shows "Calling..." until then.
- *Video*: the camera is never opened. Joining or starting a video call asks for the camera permission, but sends no
  video. Peer video is decoded with MediaCodec (H.264) onto a SurfaceView. Audio -> video upgrade is the "Video"
  button during a 1:1 call; a peer's own upgrade shows up as video frames arriving (the screen shows the video
  surface only if the call was marked video, so a peer-initiated upgrade is NOT shown yet).
- *Group calls*: start from a group chat; answering a ringing group call uses the same Answer button. No call links,
  waiting rooms or participant list yet.
- *Privacy*: "Calls (who can call me)" (Everyone / Only my contacts) next to the other privacy settings.
- *Business details*: card layout, open-now chip, full week with today highlighted (in the business time zone).
  Verified badge and catalog are NOT available: upstream's profile query returns no such fields (catalog needs a
  separate auth exchange).
- DB version 10 (new `call_log` table, migration 9 -> 10).

**Guessed upstream names (first things to check if the Rust build fails)**
`Cargo.toml` feature `voip-mlow` (may need `voip` if `client.voip().call()` is gated differently); `async-channel = "2"`.
In `rust/engine/src/lib.rs` (calls section): `Event::IncomingCall(IncomingCall)`, `CallAction::{Offer, Reject, Terminate}`
field names (`call_id`, `is_video`), `IncomingCall: Clone` and `.from`, `voip().call(&jid)`, `voip().group_call(&jid)`
(name unverified), `.audio(Receiver<Vec<i16>>, Sender<Vec<i16>>)`, `.video(Receiver<Vec<u8>>, Sender<VideoFrame>)`,
`CallHandle: Clone` with pub `call_id`, `wait_ended()`, `set_muted(bool).await` (may be sync), `start_video(src, sink)`
(signature unverified), `VideoFrame.data` / `.keyframe`, `voip().terminate(&call_id, &peer, &creator)`,
`voip().reject(&incoming)`. Privacy wire name `calladd` with values `all` / `known`.
Kotlin: `AudioManager.setCommunicationDevice`, foreground service type `microphone` (needs RECORD_AUDIO granted when
the service starts).

**M22 compile fixes (round 1):** `CallHandle::call_id()` is a method; `voip().group_call` takes `&[Jid]` (the group's
members except ourselves, from the group metadata), not a group id; `Some(&&jid)` in the community-groups filter.

**M22 compile fixes (round 2):** the Rust engine now builds; added the missing `Icons.Default.Call` import in `ConversationScreen.kt`.

## 0.8.0 adoption pass (from the v0.8.0 release notes, "Upgrading from v0.7.0")

The official migration text is the "Upgrading from v0.7.0" section of
https://github.com/oxidezap/whatsapp-rust/releases/tag/v0.8.0 (0.8.0 is the latest release; guides live in
oxidezap/whatsapp-rust-docs). Done:
- `Cargo.toml`: calls need `voip-relay-native` (the native relay left `voip-runtime`) and `voip-engine-wacore`; added.
- `with_event_delivery(EventDelivery::ConcurrentUnbounded)`: the 0.8 default is a bounded mailbox (256 waiting, 16
  concurrent) that DROPS events when full; this keeps the 0.7 behavior so no message is lost in a burst.
- Features the first 0.8.0 port had stubbed with "not ported" errors, restored: poll voting (`polls().vote_raw`),
  channel reactions (`NewsletterMessageRef::new(&chat, Some(MessageId), Some(ServerMessageId))`) and the channel list
  (`newsletter().list_subscribed()`; channel pictures are empty again until a typed picture field is wired).
- Calls use the typed API: `handle.terminate()` to hang up, `take_events()` for `CallEvent::PeerVideoStateChanged`
  (the peer turning video on/off now shows the video surface).
Still stubbed ("not ported" error or unverified): channel media download (`DownloadParams` has private fields; the
plaintext constructor is unknown), `ProfilePictureLookup` variants, `download_to_writer` signature, and the bot
shutdown path (`stop()` still drops the client and aborts the task instead of `BotHandle::shutdown()`).
New in 0.8.0 but not wired yet: own-username and username lookup (`OwnUsername`, `UsernameLookup`), business catalog
(`Business`, `Catalog`), `Client::reconnect_immediately()`, inbound durability hooks.

**Call crash fix:** the call screen crashed the app when a call failed fast, because the foreground service was
stopped right after `startForegroundService()` (Android kills the app when `startForeground()` is not called). The
service now always calls `startForeground()` and stops itself on an ACTION_STOP intent; notification actions use a
real icon; any unexpected error in the call code ends the call with a toast instead of crashing; the speaker loop no
longer spins when the call is gone.

**0.8.0 adoption, compile round 1:** `CallHandle::terminate()` returns a `CallTermination` (not a Result); the hang-up
now ignores it. Everything else in the adoption pass compiled (`vote_raw`, `NewsletterMessageRef::new`,
`list_subscribed`, `with_event_delivery(ConcurrentUnbounded)`, the `voip-relay-native` / `voip-engine-wacore` features,
`take_events`).

## M23 notes (chat and viewer polish) - written without a compiler

Done:
- *Forwarded label* for other people's messages: the engine reads `is_forwarded` from the context info of any message
  type (text, image, video, audio, document, sticker, contact, location) and the message is stored with it. Quotes
  (replies) on media messages are now read too (they were only read for text).
- *Day dividers* in chats: Today / Yesterday / weekday (last 7 days) / "3 November" / "3 November 2025" (over a year).
- *Reply jump*: tapping the quoted part scrolls to the original and highlights it for 1.6 s ("not available" toast when
  the original is not stored).
- *Group chats*: sender profile picture next to the last message of each run; the header says "Name is typing…" or
  "Name is recording audio…" (name taken from that person's latest message in the chat; plain "typing…" if unknown).
- *View selectable text* in the message menu: popup, scrollable, selectable text.
- *Reaction emoji search* (the "+" picker) with search words, and new emojis (wilted rose, moai, eyes and more).
- *Profile picture viewer*: pinch and double-tap zoom, pan, tap to close at 1x.
- *Media viewer*: caption at the bottom with tappable links, swipe up expands (swipe down folds), tap hides all UI
  including the status and navigation bars.
- *Attachment tray* above the chat bar (thumbnails, larger preview, remove, caption per file, Send); the old dialog is gone.
- *Drafts*: text and attachments (with captions) are saved per chat as you type and restored until sent or cleared.
  Attachments live in the app cache, so a cache clear drops them. Voice notes are not drafted. The chat list does not
  show a "Draft:" preview yet.
- *Chats list*: long press opens a popover (Select / Pin / More); selection mode with Pin and Create group (1:1 chats
  only) via the new `create_group` engine call; pinned chats stay on top (local only, stored on the device).
- *Chat options (3 dots)* is a popover now (mute, rename, hide, delete, more).
Guessed upstream names (Rust): `whatsapp_rust::features::groups::{GroupCreateOptions, GroupParticipantOptions}` (public
path), `GroupCreateOptions { subject, participants, ..Default::default() }`, `create_group(..).metadata.id`.

NOT done yet (still on the list): channel image download (needs the `DownloadParams` plaintext constructor),
@mentions (sending and showing) and the search filters (date, from a person, mentions), GIF autoplay setting and
animated stickers, pinning messages in groups, audio playback speed (with hold for 2x), status work (merge the same
person across days, create status, my status leftmost with a divider).

**M23 compile fix (round 1):** `features::groups` is private; `GroupCreateOptions` / `GroupParticipantOptions` are imported from
`whatsapp_rust::features` (like `GroupSubject` already is).

**M23 compile fix (round 2):** `GroupCreateOptions` is non_exhaustive and has no `Default`; now built with
`GroupCreateOptions::new(subject).with_participants(..)`.

**Call closes right away / peer "reconnecting forever" (M22 follow-up):** the cause is not known yet. Now: the engine's last raw call
event is shown small on the call screen, the reason the call ended (`wait_ended()` result) is kept on the Calls tab under
"Last call problem", the engine call is terminated whenever this side gives up (so the peer's phone stops ringing /
reconnecting), and a failure after the call was placed also hangs it up. Send the text of "Last call problem" and the
small status line.

**Channel media download:** restored with `DownloadParams::plaintext(direct_path, &file_sha256, file_length, media_type)`
(per the 0.8.0 migration note: `encrypted(..)` / `plaintext(..)` replace struct literals and return a Result; plaintext
needs a 32-byte hash). The argument order of `plaintext` mirrors `encrypted` and is not verified.

**Call ends before connecting:** `wait_ended()` returns `()` (no reason). The Calls tab card now lists the engine's last 12 raw call events
(selectable, copyable) so the cause can be read from them.

**Calls, relay failure (M22 follow-up 3):** engine events showed
`MediaSetupFailed("relay transport connect failed: relay connect: <ip>:3480 ... dtls self-signed cert: Unsupported key_pair ...")`.
That string comes from webrtc-rs's DTLS crate (inside upstream's native relay): it generated a self-signed certificate
whose key type it does not accept (its `is_compatible` check for Ed25519 / ECDSA P-256 / RSA failed), which points at the
`rcgen` crypto backend the relay is built with, not at the app. Experiment 1 (this build): use the documented `voip`
feature profile instead of the hand-picked subset. Experiment 2 if it still fails: add a direct `rcgen` dependency
(same major as the one in Cargo.lock) with only the `ring` backend, or report it upstream (oxidezap/whatsapp-rust)
with the Android target and the message above. Nothing in the app's own audio/UI code is involved.

**Calls (follow-up 4):** the documented `voip` profile ended every call at once with no events (and no relay error), so the
feature subset (`voip-mlow` + `voip-engine-wacore` + `voip-relay-native`) is back, plus a direct `rcgen 0.13` dependency with
the `ring` backend as an experiment for the DTLS "Unsupported key_pair" error. The call card now also shows an engine
timeline ("call registered", "no event queue", "wait_ended returned").

**Calls (follow-up 5): "there is no reactor running, must be called from the context of a Tokio 1.x runtime".** My bug:
`call_pull_audio` / `call_pull_video` called `runtime().block_on(tokio::time::timeout(..))`; the timeout was constructed as an
argument, i.e. outside the runtime, which panics. It now sits inside an `async` block. That panic reached the audio loop and
ended the call, so this may be what made the screen close; the relay certificate error from before may still follow.

**Calls (follow-up 6):** the card shows `engine: call registered` -> `MediaSetupFailed("relay transport connect failed: relay connect:
<ip>:3480: dtls self-signed cert: Unsupported key_pair; <ip>:3478: ...")` -> `wait_ended returned`. So the call is placed, the relay
is reached, and the DTLS layer inside upstream's native relay fails while generating its self-signed certificate (webrtc-rs
`CryptoPrivateKey::from_key_pair` accepts only Ed25519 / ECDSA P-256 / RSA keys). The repo has no `Cargo.lock`, so transitive
crates (rcgen, ring, rtc-dtls) float to whatever is newest at build time; the DTLS crates use rcgen 0.13 or 0.14 depending on
the line. This build forces the `ring` backend on both rcgen lines (experiment). If it persists: report it upstream
(oxidezap/whatsapp-rust) with the Android target, or pin the transitive crates to upstream's own Cargo.lock by committing it
to `rust/` (copy it from the whatsapp-rust 0.8.0 tag; CI then resolves identical versions).

**Calls (follow-up 7) - cause found:** `rcgen` 0.14.11 and 0.14.12 changed `KeyPair::generate()` from ECDSA P-256 to P-384
(see `key_pair.rs`: `generate_for(&PKCS_ECDSA_P384_SHA384)`). whatsapp-rust 0.8.0 builds the relay's DTLS certificate with
`rtc-dtls 0.21.1` -> `rcgen::generate_simple_self_signed`, and `CryptoPrivateKey::from_key_pair` there accepts only Ed25519,
ECDSA P-256 and RSA, hence "Unsupported key_pair". Upstream's lockfile pins rcgen 0.14.10; this repo has no `Cargo.lock`, so
builds resolved 0.14.12. Fixed by pinning `rcgen = "=0.14.10"` in `rust/engine/Cargo.toml`. Other floating transitive crates can
break the same way: committing upstream's `Cargo.lock` (whatsapp-rust v0.8.0 tag) into `rust/` would pin all of them; the CI
already uploads the resolved `rust/Cargo.lock` as an artifact.

## M24 notes (after calls worked)

- *Audio speed*: a chip next to each voice/audio bubble (1x -> 1.5x -> 2x -> 0.75x on tap, one speed for all messages);
  holding it plays at 2x until released. Applied only while playing.
- *Animated stickers* (animated WebP) play through ImageDecoder; *GIFs* (WhatsApp sends them as looping mp4 with the
  `gif_playback` flag, carried as the file name "GIF.mp4") play inline, muted, in a loop. Settings -> Chat display ->
  "Autoplay GIFs and animated stickers" (default on); off shows a still picture, tap opens the viewer. GIFs you send
  are not flagged (forwarded GIFs lose the flag too).

## M25 notes (statuses, group read receipts) - written without a compiler

- *Statuses*: "My status" is always the first entry of the strip (tap to view yours, "+" to post), then a divider, then
  everyone else. A person is one entry whatever ids they used (phone number or LID, via `AvatarStore.personKey`), and the
  viewer plays all their statuses in time order. Create status (text on a colour, photo or video with caption) goes to all
  saved contacts and 1:1 chat partners (phone-number ids). Engine: `post_status` uses `client.status().send_text /
  send_image / send_video` with the 0.7-era signatures (`FontType::SYSTEM`, `&recipients`, `Default::default()` options);
  unverified against 0.8.0. Your own status is stored locally on success; "who viewed it" is not shown.
- *Group read receipts*: every delivered/read receipt now carries who sent it; groups keep one row per member and message
  (table `receipts`, DB version 11). Under your most recent message that somebody read, up to three small profile pictures
  of the readers are stacked, with a fourth bubble "N+" for the rest. WhatsApp only sends per-member receipts for members
  with read receipts enabled; the message-info screen does not list them yet.
- NOT done: @mentions (send and show), search filters (date, from a person, mentions), pinning messages in groups,
  poll vote details (who voted; needs the poll's "hide voter names" field name from the proto).

**M25 compile fixes (round 1):** import `OutgoingStatus` in `RustMessagingClient.kt`; the reader-stack state is declared before
the message list (it was declared after its use). The Rust side (including `post_status`) compiled.

## M26 notes (mentions, search filters, message pins, poll voters) - written without a compiler

- *@mentions (groups)*: typing "@" in a group chat shows the matching members above the bar; picking one inserts "@Name ".
  On send the text carries "@<number>" (as WhatsApp does) and the members' ids go in the message's `mentioned_jid`; the
  receiver's app shows the name. Incoming mentions are stored (`messages.mentions`) and "@<number>" is shown as "@Name"
  (names come from member lists and earlier messages; unknown people stay as the number). Mentions in replies work;
  forwarded messages are sent without mentions. Mention highlighting/notifications for "mentioned me" are not done.
- *Search filters*: in the chat search bar: From (anyone / me / a person), Date (one day) and, in groups, "Mentions me".
  They combine with the text query; with only filters set, all matching messages are listed. A person is matched under any
  of their ids.
- *Pinning messages*: group chats only. Message menu -> Pin (24 hours / 7 days / 30 days) or Unpin; a banner under the top
  bar shows the pinned message (tap to jump, next tap shows the next pin). Obeys WhatsApp: at most 3 pins (a 4th replaces the
  oldest) and, when the group lets only admins edit group settings, only admins see the option. Pins from others arrive as
  `pin_in_chat_message` and update the banner. Sent through `send_message` with the proto's pin message and
  `message_add_on_duration_in_secs`; the enum values `PIN_FOR_ALL` / `UNPIN_FOR_ALL` follow waproto's naming (unverified).
- *Poll votes*: "View votes" under a poll lists who chose which option (you included). Polls created with
  `hide_participant_name` show only counts, never names. Votes you cannot decrypt are not shown.
- DB version 12 (`messages.mentions`, `pinnedUntil`, `pollHideNames`).

**M26 compile fix (round 1):** `PinDurationDialog` is called with named `onPick` / `onDismiss` arguments.

## M27 notes (follow-ups to M26) - written without a compiler

- *Pin duration*: pins now really expire. The screen re-checks the pins every 20 s (the database query used to freeze "now"
  when it was created). A pin from someone else that arrives without a duration lasts 7 days (before: it expired at once).
- *Mention popover*: a popup above the message bar, three rows visible, scrolls for more, does not take focus (the keyboard
  stays). You are never offered (checked by id, phone number and person identity). Names are cleaned of raw id tails such
  as "@s.whatsapp.net" (those came from stored sender names that were the raw id).
- *Seen markers in groups*: one marker per member under the LAST of your messages that member read (up to three small
  pictures, then "N+"); they move down as people read further. Message info for your group messages now lists "Read by"
  and "Delivered to" with names and times (only members with read receipts on).
- *Group senders, Discord style*: the sender's picture and name appear only on the first message of a chain (consecutive
  messages of one sender, at most 20; any other sender, or you, ends the chain); the chain's other messages show neither.
- *Statuses*: swipe up on your own status lists who viewed it (needs the viewers' read receipts; those with read receipts
  off never appear). Repeated statuses (same person, kind, size and text within 10 s; e.g. my local copy plus the server's
  echo) are shown once; the real cause of the duplicates was not found, this hides them in the strip and the viewer.
- Assumption: "respect the poll duration" was read as the PIN duration (polls have none).

## M28 notes (follow-ups) - written without a compiler

- *Poll end time*: `PollCreationMessage.endTime` is stored (`pollEndsAt`, DB version 13) and respected: the poll shows
  "Ends <time>", and after that "Poll ended"; options are disabled and no vote is sent (the repository refuses too). The
  value is read as seconds (milliseconds if it is clearly too large for seconds). Creating polls with an end time is not
  offered.
- *Reshared statuses*: the status attribution in the context info ("reshared from mention / post") is read and shown as
  "Reshared" in the status viewer header (`messages.reshared`). The duplicate statuses you saw are probably such
  reshares or re-sent copies; same person + same media size is now collapsed to one (the copy with a caption wins, a
  reshare never replaces an original). A reshare of different media stays separate and is labelled.
- *Seen markers*: they were drawn inside the swipe wrapper, whose children are stacked on top of each other, so they sat
  on the bubble. They are now a separate row under the bubble (and its time).
- *Long press with the keyboard open*: the keyboard is hidden first, the app waits until it is gone (max 1.5 s), then
  measures the message and shows the action dock, so it appears at the right place.
- *Message info* (your group messages): "Read by" and "Delivered to" are collapsed; tap a heading to open it.

## M29 notes (group send errors, duplicates) - written without a compiler

- *whatsapp-rust 0.8.0 -> 0.9.0* (the project's release notes, "Upgrading from v0.8.0"): the release has group roster and retry fixes
  (a 420/421 group ack now clears stale group data, phash-mismatch retries, "stranded" members recovered), the zombie
  connection fixes, dropped upload/download futures that now stop their work, and call fixes. Needed change here: with
  `default-features = false` no TLS crypto provider is selected any more, so the feature `ring` was added. The `rcgen =0.14.10`
  pin stays (rtc-dtls 0.21.x accepts it). Nothing else in the release's "signature changes" list is used by this app. Test: reconnect,
  receive after a restart, send in a group (the release's own advice).
- *"v1=received a server error response: code=400, text=bad-request"*: "v1=" is only the app's exception wrapper; the server answered
  400 to a message / poll vote of a group. Not reproduced. 0.9.0's group roster fixes are the best known candidate; the diagnostics
  below show which group and what was sent.
- *Diagnostics* (Settings -> Diagnostics): the last 120 engine send attempts (text, media, poll vote, status, call) with start / ok /
  failed, duration and thread. Two "start" lines for one tap = the app sent twice; one start but a duplicate on the other side =
  the duplicate happens below the app (upstream retry). Please send the lines around a duplicated video.

## M30 notes (statuses, About, notifications; duplicate photos) - written without a compiler

- *Duplicate photos / statuses (found)*: the Diagnostics log showed every send once, so nothing is sent twice. The receiving side
  showed an image twice that the phone showed once: WhatsApp "dual uploads" a photo or video (a standard copy, then an
  HD/original copy as a second message whose `message_association` type is `HD_IMAGE_DUAL_UPLOAD`, `HD_VIDEO_DUAL_UPLOAD`,
  `ORIGINAL_*_DUAL_UPLOAD`, `HEVC/AV1/STREAMED_HD_VIDEO_DUAL_UPLOAD`) and the official apps merge them. On statuses the second copy has
  no caption (the "duplicate without caption" seen before). It only happens when the sender uses HD, hence the inconsistency.
  The engine now drops the associated copy (`is_dual_upload_copy`); the first message is kept (the HD version is not fetched).
  Albums (`MEDIA_ALBUM`) are different messages and are kept.
- *About*: Settings -> About: "Keep my About" with the text to keep; it is set again once 23 hours have passed, checked on every
  connect and hourly while the app runs. Needs the connection service to stay alive; WhatsApp's own duration choice is not
  touched.
- *Statuses*: minimized to a thin row of small overlapping avatars (unseen ringed); a pull-down at the top opens the full strip, the
  next pull-down reloads; scrolling the chat list folds it again. "My status" opens a popover: Add status / View status (greyed
  out when nothing is up) / Status history. History: all my statuses, newest first, with the number of views (tap for the names);
  they are no longer purged after 24 h and stay until "Clear". Text statuses show their own background colour (incoming and mine).
- *Notifications*: being mentioned (by id or @all) notifies even in a muted chat ("Mentioned you: ..." / "@all: ..."); new statuses give a
  quiet notification (own channel, minimum importance; Settings -> Notifications -> Status updates).
- DB version 14 (`messages.statusBg`).
- Next zip: chat polish (@all sending, cursor after a mention, popovers without "More...", exact times on old messages, replies to statuses).

## M31 notes (status polish + chat polish) - written without a compiler

- *Statuses*: the minimized avatars are now in the middle of the top bar (no "Status" label); the full strip animates open and
  closed. The pull-down was rebuilt: a short pull at the top of the list (about 14 dp) opens the strip and swallows the gesture,
  so the reload icon no longer shows for it; once the strip is open the next pull reloads (`Modifier.pullToRefresh` with
  `enabled = strip open`). Scrolling the list folds the strip again.
- *About*: the Settings switch is gone. The About set in the profile is the text that is kept: it is set again after 23 hours
  (checked on connect and hourly), and an expired About that reads back empty no longer overwrites the saved text. A note on the
  profile screen says so.
- *@all*: the mention list offers "@all" first (when you type "@", "@a", "@al", "@all", "@e..."); sending it sets WhatsApp's own
  non-id mention marker (`non_jid_mentions = 1`) and also lists every member except you, so all are notified. Incoming @all
  is recognised (notification even in a muted chat, "Mentions me" filter).
- *Cursor*: after picking a mention the cursor goes to the end of the text (the field now keeps its own selection).
- *Popovers*: the chat list long-press and the chat's three-dot menu now list everything directly (mute / unmute, add contact or
  rename, hide / unhide, delete) next to Select and Pin; the "More..." entry and its intermediate dialog are gone (rename, mute
  time, add contact and delete confirmation still open their small dialogs).
- *Times*: every message bubble shows its exact send time (HH:mm), however old; the day dividers carry the date.
- *Replies to a status*: the quote shows "[status]"; tapping it opens that person's status viewer while the status still exists
  (24 h), otherwise "Status expired". Replies to my own status work the same way.

## M32 notes - written without a compiler

- *Status strip as a collapsing bar*: its height follows the scroll. Scrolling the chat list up first folds the open strip (the list
  does not move until it is closed); pulling down at the top opens the strip before the list moves; on release it snaps open or
  closed (a pull that opened a fifth opens it fully, a fold that closed a fifth closes it). The mini avatars in the top bar fade
  out as the strip opens; tapping them no longer does anything. Reloading (pull-to-refresh) only works while the strip is fully open.
- *Chat list*: when a new message moves a chat to the top and the list was at the top, the list scrolls to show it.
- *Bottom bar*: slides in/out with the screen transition (same 170 ms) when a chat is opened or closed.
- *Calls*: the call screen shows the number first, the @username below it when known, then the saved / profile name (groups: the
  group name only). Numbers of anonymous-id callers come from the member lists the app has seen.
- *Status reply*: the reply goes to the chat that already exists for that person (number or anonymous id) instead of making a new
  one; duplicate 1:1 chats of the same person are merged (also once at startup, after 5 s, using the ids the app knows).

## M33 notes - written without a compiler

- *Status header animation* (modelled on the screen recording you sent): the strip's height follows the scroll; its content grows out of
  the top centre (scale 0.55 -> 1, fading in) while the mini avatars in the top bar shrink and fade away (scale 1 -> 0.6). The title is
  never faded and sits in its own place, so it cannot overlap the strip.
- *Reload*: while a reload pull is in progress the strip is not folded (the pull shrinks / cancels by itself when you drag back up), and
  while the list is reloading the list cannot be scrolled or flung until it has finished (`userScrollEnabled = !refreshing`).
- *Group calls*: an incoming group call now carries the group id (`IncomingCall.group.group_jid`), so the call screen and the call log
  show the group name (plus "Group call"); the caller's username from the call stanza is used when the app does not know one.
- *Links in the media viewer caption* use the same `LinkText` as chats (confirmation first, https blue / http red). The address in the
  confirmation dialog is coloured too, but it is plain text (not clickable).
- *Bottom bar* slides sideways with the screen transition (out to the left by a quarter of the width when a chat opens, back in from
  there when it closes), same 170 ms.
- *Channel feed*: a small up arrow appears after scrolling down more than a screen and returns to the newest post.

## M34 notes - written without a compiler

- *Replies to a stacked set of photos (album)*: WhatsApp quotes the album header message ("4 photos"). The header has no bubble here, so
  the quote showed "Message" and tapping it said "The original message is not available". Now: the engine labels a quoted album
  "N photos" / "N videos" / "N photos and M videos" (from `album_message.expected_*_count`), and each picture of an album remembers its
  album id (from its message association, type media album -> parent key; `messages.albumId`, DB version 15). Tapping the quote jumps to the
  first picture of that album and highlights all of them. Albums received before this build have no album id (their pictures stay
  unlinked); only photos / videos that arrive from now on are linked.

## M35 notes - written without a compiler

- *Status morph (redone)*: the mini avatars and the open strip are now the same row of pictures, not two layers that cross-fade. The row
  is seated in the middle of the top bar when minimized (small, overlapping), and moves down below the title, grows (26 -> 52 dp),
  spaces out and shows names as the header opens; "My status" and the people beyond the first five slide in. The strip is centered
  (it scrolls sideways only when there are more people than fit). Taps only work once it is open; the title is untouched.

## M36 notes - written without a compiler

- *Group calls*: "group call target cannot be the local user": the call API refuses a roster containing the local user under any id; the
  engine now compares without device suffix against both our phone-number id and our anonymous (LID) id, and the call is bound to the
  group (`.group(jid)`), so the other members see it as the group's call.
- *Call log rows doubled*: two end signals (my hang up and the engine's "ended" event) both logged the call because the state was
  cleared after the (suspending) database write. The end of a call is now claimed first, a call id is logged once (also enforced in
  the repository), and a repeated offer of the same incoming call (it is offered to several ids / devices) is ignored instead of being
  treated as a second, busy call.
- *Status row*: centered only while minimized (middle of the top bar); open, it sits at the left (the row slides over while it opens).
- *Send size limit*: 64 MB -> 256 MB (documents and media). The file is still read into memory for the upload (the engine
  encrypts it in memory), so far larger files (WhatsApp's own limit is 2 GB) need the streaming upload (`upload_stream` +
  `encrypt_media_streaming`); not done.
- *Search*: a "Media" filter (photos, videos, audio and voice, documents, links) next to From / Date / Mentions.
- *Size and speed*: CI now builds the RELEASE variant (same signing key, same application id, so it installs over the debug build):
  R8 code shrinking + resource shrinking (`app/proguard-rules.pro` keeps UniFFI / JNA and Room entities; crash stack traces keep
  file names and line numbers). The debug build ran Compose unoptimised and was the main cause of sluggishness. The Rust engine
  now builds with `opt-level = 3`, fat LTO and one codegen unit (slower CI, smaller and faster library). The APK artifact is
  `app/build/outputs/apk/release/app-release.apk`. If something misbehaves only in this build, change the workflow back to
  `assembleDebug` to compare.

## M37 notes (clip, numbers, performance) - written without a compiler

- *Clipped mini status*: the first picture was pushed 9 dp left by the negative spacing of the row (the spacer before it counted as an
  item) and cut off by the scroll container. The left padding is now on the row itself.
- *Long numbers instead of phone numbers*: people known only by an anonymous (LID) id were shown with that id's digits. The engine now
  asks the account's id map (`get_lid_pn_entry`, `phone_for_lid`): the call screen shows "+number" (the name line is replaced when it
  was just the long id), new call log rows get the number as their name, and old rows with a long digit-only name look it up when
  shown. If the id map has no entry for that person the long id still appears (nothing else knows the number).
- *Sluggishness (measures I could take without profiling)*:
  1. profile pictures were decoded ON THE MAIN THREAD, per avatar, on every recomposition (and the status animation recomposed them
     every frame): now loaded on an IO thread, sampled down to ~192 px, kept in a byte-sized memory cache, and the last picture shown
     is reused at once (`Avatar.kt`);
  2. pictures in bubbles / the attachment tray were decoded again every time a row scrolled back in: now cached (24 MB);
  3. the status animation recomposed the whole chat list every frame (it read the animation value while composing the screen): the
     value is now read only while measuring / drawing, and the reload gate uses `derivedStateOf`;
  4. a safety net closes the status strip whenever the list is scrolled away from the top (the "did not minimize" case: a scroll
     event sequence that skipped the fold);
  5. last round: release build with R8 and engine LTO. If it still feels slow, a debug build with Android Studio's profiler or
     `adb shell dumpsys gfxinfo com.classic.whatsapp` would show which screen drops frames; the conversation screen is the largest.

# Changes

Entries under a released version are **generated when the release is cut**, from the `pr-` label on each merged
pull request (`.github/release.yml`), see [RELEASING.md](RELEASING.md). There is nothing to add here for an
ordinary change: label the pull request and give it a title that reads as a changelog line.

`Unreleased` is for the exception, something a host has to **act** on: a renamed port method, a port gaining a
requirement, a new build setting, a core or SDK bump that changes what the host resolves. Write that here by hand,
and the release carries it into its own section above the generated list, where a host bumping the version will
actually read it. The matrix-rust-rtc core's own history is the core's:
[its CHANGELOG](https://github.com/element-hq/matrix-rust-rtc/blob/main/CHANGELOG.md) and its release notes.

## Unreleased

- `ElementCallController.setOnHold` and `ElementCallSnapshot.isOnHold`: a host whose calls run in Telecom calls it when the
  system sets the call inactive or active. A host with its own RTC client implements `MatrixRtcMediaSession.setOnHold`.

## 0.2.0 - 2026-12-03

- The call lobby (feature-hq 045): a group call opens on a lobby, and nothing reaches the room until the user taps Start
  or Join. `ElementCallData.isAudioCall` is replaced by `intent: MatrixRtcCallIntent?`: the user's choice, or null when
  they join a call in progress without choosing, and the call's own intent then applies. Never pass video as a default.
- `ElementCallData.isDm` is required: whether the room is a DM, from the host's own room. It decides the lobby and the
  ring; the room context's `isDm` no longer does. `ElementCallData.skipsLobby` (default false) goes straight in, after
  a pre-call screen of the host's own. A DM never shows the lobby.
- A lobby does not report `onCallStarted`: it is reported at Join, and a lobby closed without one reports neither it
  nor `onCallEnded`. `ElementCallConnection.Lobby` is a new state: an exhaustive `when` over the connection gains it.
- `ElementCallController` gains `join()`, `ownCameraFrames` and `setCallScreenVisible`. `ElementCallActivity` reports
  the last; a host drawing the call screen elsewhere calls it from its `onStart` and `onStop`. A host's bar or
  notification that read `callData.isAudioCall` reads `ElementCallSnapshot.settledIntent`.
- `ElementCallColors` gains `stageGlow`, the teal-to-blue glow at the end of the stage. It is defaulted; a host theming the
  call passes its own brush.
- For a host with its own RTC client: `MatrixRtcClient.camera()`, `MatrixRtcLocalCamera`, `MatrixRtcRoom.callIntent`,
  `memberCountUpdates` and `joinCall(intent = …)`, and `MatrixRtcCall.connectMedia(camera = …)`.
- matrix-rust-rtc 0.6.1 (`io.element.android:matrix-rtc-android`): a host pinning the core aligns it. `MatrixRtcReceiveStats`
  gains `codec`, for a host with its own RTC client.
- Developer options gain LiveKit get_token (spec 049, temporary in the core). `ElementCallPreferencesStore.allowsLivekitGetToken`
  defaults to off and unkept: a host with its own store keeps it to make the choice stick. `MatrixRtcCall.connectMedia`
  gains `allowsLivekitGetToken`, for a host with its own RTC client.



### What's Changed

✨ Features
* Add a call lobby (for groups): preview the camera and see who's in the call before joining by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/98
* Add LiveKit get_token to Developer options by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/101

🐛 Bugfixes
* Fix avatar vertical alignement by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/96
* Stop a refused call notification update from crashing the app by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/99
* Give the ongoing call notification's mute button a readable fill by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/102

Dependency upgrades
* Update matrix-rust-rtc to 0.6.1 by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/100


**Full Changelog**: https://github.com/element-hq/element-call-android/compare/v0.1.2...v0.2.0

## 0.1.2 - 2026-11-18

- The call settings (feature-hq 043). `ElementCallOptions.membershipFormat` is removed: the format is a device preference,
  `ElementCallPreferencesStore.membershipFormat`, Room state until the user changes it in Developer options. A host
  that chose the format passes its own store to `ElementCallStack.Builder.preferencesStore`.
- `ElementCallPreferencesStore` replaces `reactions` with `showsReactions` and `playsReactionSounds`, and gains
  `membershipFormat` and `videoCodec`; `ElementCallReactionsPreference` is removed. A store of the host's own implements
  them. The old On / Silent / Off value is not carried over: everyone starts with reactions shown with their sound.
- `ElementCallController` replaces `setReactionsPreference` with `setShowsReactions` and `setPlaysReactionSounds`, and
  gains `setMembershipFormat`, `setVideoCodec` and `videoCodecs`. `MatrixRtcClient` gains `supportedVideoCodecs()` and
  `MatrixRtcCall.connectMedia` a `videoCodec`, for a host with its own RTC client. `ElementCallFailure.Other` gains
  `isJoinFailure`.
- `ElementCallIcons` gains `settings` (Compound's settings-solid) and `developerOptions` (Compound's advanced-settings),
  with no defaults: a host constructing it passes both, Element X from `CompoundIcons`.
- Native call analytics (feature-hq 044). `ElementCallStack.Builder.analytics` takes an `ElementCallAnalytics`, which
  receives four events per call (`ElementCallAnalyticsEvent`); the default, `NoOpElementCallAnalytics`, drops them. A host
  forwards each event's `name` and `properties` unchanged, with the user's analytics consent. Hang up before cancelling the
  stack's scope, or the call's end is not reported.
- `ElementCallFailure.JoinRefused` is a class carrying the homeserver's `errcode`: a host matching it by value matches by
  type. `MatrixRtcJoinException` gains `SlotClosed`, for a host with its own RTC client.



### What's Changed

✨ Features
* A settings menu with Preferences and Developer options, choosing the membership format and video codec by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/92
* Call analytics: the host receives join, outcome, failure and end events for each call. by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/93


**Full Changelog**: https://github.com/element-hq/element-call-android/compare/v0.1.1...v0.1.2

## 0.1.1 - 2026-11-12



### What's Changed

🧱 Build
* Always publish a release to Maven Central, with a skip_maven_central input for recovery by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/90


**Full Changelog**: https://github.com/element-hq/element-call-android/compare/v0.1.0...v0.1.1

## 0.1.0 - 2026-11-12

- Core: matrix-rust-rtc `0.5.0`, from Maven Central. A host drops its Ivy repository over the core's GitHub release;
  `mavenCentral()` resolves the core and the JNA it needs.



### What's Changed

🧱 Build
* Resolve the matrix-rust-rtc core from Maven Central by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/87


**Full Changelog**: https://github.com/element-hq/element-call-android/compare/v0.1.0-rc.11...v0.1.0

## 0.1.0-rc.11 - 2026-11-10

- `ElementCallFailure` gains `MicrophoneRefused`: an exhaustive `when` over it needs the case.
- A refused microphone now fails the call with `Failed(ElementCallFailure.MicrophoneRefused)`, no longer `Failed(Other(...))`.
- `ElementCallNavigator` gains `openAppSettings()`: a host drawing `ElementCallScreen` with its own navigator implements it.
- `MatrixRtcCall` gains `intent`, voice or video as the join settled it: a call of the host's own implements it.
- Core: matrix-rust-rtc `0.5.0-rc.11`; a host's Ivy repository must point at the `v0.5.0-rc.11` asset.
  `MatrixRtcConnectionLossReason` gains `TOKEN_ENDPOINT_UNSUPPORTED`, the homeserver offering no `get_token`.
- The reference `SdkMatrixBackend.livekitToken` now makes the `get_token` request itself, as a workaround until the
  SDK bindings expose it (matrix-org/matrix-rust-sdk#7428); copy it to join MSC calls and `url`-only transports.
- `ElementCallIcons` gains `reaction`, the control bar's way into the reaction picker: a host passing its own icons maps
  Compound's `reactionSolid`. `ElementCallColors` gains `borderInteractiveSecondary`, defaulted: a host passing its own
  colours maps Compound's.
- `ElementCallController` gains `reactionCatalogue` and `sendReaction`, and `MatrixRtcCall` gains `sendReaction`: a
  controller or call of the host's own implements them.



### What's Changed

✨ Features
* Support sending reactions 🎉 by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/81
* Gracefully handle microphone and camera permissions by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/85

🐛 Bugfixes
* Joining a voice call from the room no longer turns the camera on by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/83

🧱 Build
* Bump matrix-rust-rtc to 0.5.0-rc.11 by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/84


**Full Changelog**: https://github.com/element-hq/element-call-android/compare/v0.1.0-rc.10...v0.1.0-rc.11

## 0.1.0-rc.10 - 2026-11-04

- Core: matrix-rust-rtc `0.5.0-rc.9`; a host's Ivy repository must point at the `v0.5.0-rc.9` asset.
- `MatrixBackend` gains `livekitToken` (MSC4195 `get_token`, for a transport with a bare SFU `url`); copy the
  reference backend's, which answers `M_UNRECOGNIZED` until the SDK bindings expose it.
- `MatrixRtcMembershipFormat.CURRENT` is `MSC`, and `STICKY2025` is gone: a 2025 membership is still read.
- `MatrixRtcCallEvent.Reaction` gains `sound`, the core's asset name for it.
- The reference backend needs `sdk-android` 26.11.01-nightly, resolved from its GitHub release (see
  `settings.gradle.kts`): `RtcTransport.LiveKit` carries `url` and `serviceUrl`, both optional.
- Tile stats are in the new Preferences sheet's Developer options, shown only with
  `ElementCallOptions.isDeveloperModeEnabled`; a long press on a tile no longer toggles them. A host passes its own
  developer mode there.
- `ElementCallController` gains `preferences`, `reactions`, `isDeveloperModeEnabled`, `setReactionsPreference`,
  `setSoundEffectsVolume` and `playSoundEffectsVolumeSample`, and `MatrixRtcCallEvent` gains `Reaction`: a controller of
  the host's own implements them, and a `when` over the events covers the new case.
- The user's reaction and sound effects preferences are kept on the device, in the SharedPreferences file
  `element_call_preferences`. A host whose backup rules restore onto other devices excludes it, or passes its own
  `ElementCallPreferencesStore` to `ElementCallStack.Builder.preferencesStore`.



### What's Changed

✨ Features
* A tile's missing key shows the key icon in normal tint, a decryption error in red by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/76
* Support reading and showing call reactions, with new settings. by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/78

🧱 Build
* Translate the call screen from the element-call Localazy project by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/77

Dependency upgrades
* chore: bump matrix-rust-rtc 0.5.0-rc.9 by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/79


**Full Changelog**: https://github.com/element-hq/element-call-android/compare/v0.1.0-rc.9...v0.1.0-rc.10

## 0.1.0-rc.9 - 2026-10-27

- The full-screen call is `ElementCallActivity`, the library's own Activity in its own task, so a call answered on a
  locked phone shows over the keyguard without the host's Activity. The host's `Application` implements
  `ElementCallActivity.Host` (README, host requirement 4), and `ElementCallPictureInPicture.attach` moves into its
  `onCallActivityCreated`; `ElementCallPictureInPicture.onUserLeaveHint` and the host Activity's
  `supportsPictureInPicture` go. `ElementCallOverlay` draws only the bar; a minimized video call is the call screen
  in picture-in-picture, and `ElementCallFloatingTile` is gone. `ElementCallNavigator` gains `minimize()`.
- `ElementCallController` gains `pictureInPictureSource` and `pictureInPictureEntry`, with their setters: where the
  tile the floating window shows is drawn, and where its content is drawn on the way in. A controller of the host's
  own implements all four.
- The library no longer depends on the Matrix Rust SDK, and `element-call-matrix` is gone. `ElementCallStack.Builder`
  takes the core's `org.matrix.rtc.MatrixBackend` over the host's own client; `sample/…/matrix/SdkMatrixBackend.kt`
  (with `SdkElementCallRoomContext`) is the reference over the Rust SDK to copy. `ElementCallSdkTransport`,
  `ElementCallMatrixTransport`, `ElementCallMatrixRoom` and the `call.api.matrix` types are gone; tests fake the
  backend with `FakeMatrixBackend`. `element-call` exposes the core's AAR as an `api` dependency.
- Media keys are received for the whole session, and a sender is confirmed as the host's client decides: the
  reference backend confirms a sender unless its shield is red, after the SDK's own sender trust requirement.
- The core's 034 bindings: a `MatrixBackend` error carries `retryAfterMs` and `permanent`, `FfiEventEncryption`'s
  `senderCrossSigned` is `senderConfirmed`, and `relations` answers an empty list when the client cannot serve it. Copy
  the reference backend's `SdkFailures.kt` and `relations`. Tiles and participants have `connection` and
  `unableToDecrypt` for `isReachable`; a join the core gives up on fails with a `MatrixRtcJoinException`.
- `ElementCallConnection.Failed` carries an `ElementCallFailure` rather than a message, and a call whose media server is
  lost past the core's budget now ends there, its screen saying why until the user closes it (`hangUp()`), rather than
  closing at once. `ElementCallIcons` gains `error`.
- `ElementCallController.reportConnectivity(isOnline)` is new and optional (README, host requirement 6); a host
  implementing `ElementCallController` or `MatrixRtcClient` itself adds it, and `signallingHealth()` on the latter.
- `ElementCallConnection.Degraded` is gone: what is interrupted is `ElementCallSnapshot.interruptions`, grouped into
  our server, our media and others' media, and `ElementCallIcons` gains `interruptions`, `keyOff`, `chevronRight`, `unavailable` and `spinner`.
- Core: matrix-rust-rtc `0.5.0-rc.8`; a host's Ivy repository must point at the `v0.5.0-rc.8` asset.
- `MatrixBackend.sendDelayedEvent` is `sendDelayedStateEvent` and `sendDelayedStickyEvent`; the reference backend refuses both.
- The reference backend needs `sdk-android` 26.10.23: its sends no longer let the SDK retry, leaving retries to the core.
- No dead man's switch until the SDK bindings have delayed events: the reference backend refuses them, and the core
  joins without one (docs/FEEDBACK.md, "SDK backend").



### What's Changed

✨ Features
* Spec034: resilience to transient network and infrastructure failures  by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/68

🐛 Bugfixes
* Let our inline tile go fullscreen in a small call by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/60
* Re-read the joined members on every member event, not on a count change by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/64
* PIP: Shrink what the floating window will show, not the whole call screen by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/67

⚠️ API Changes
* **breaking** Remove rust-sdk dependency and widget-driver stop gap by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/62
* Show the call screen in an Activity of its own, over the lock screen by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/65
* chore: bump matrix-rust-rtc 0.5.0-rc.8 by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/72

🧱 Build
* Chore: Immutable release by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/73


**Full Changelog**: https://github.com/element-hq/element-call-android/compare/v0.1.0-rc.8...v0.1.0-rc.9

## 0.1.0-rc.8 - 2026-10-15

- `ElementCallData.isStartingCall` is required: true when the user chose to call, false when they answer a ring or
  join a call in progress. In a DM it decides whether the other person's phone rings, so it must come from what the
  user did, never from whether the room already has a call (feature-hq 030). `ElementCallOptions.ringLifetime` sets
  how long a DM call rings, 90 s by default.
- `ElementCallLifecycleListener.onCallEnded` gains the `ElementCallEndReason`; a host with a system call surface
  reports `DECLINED`, `UNANSWERED` and `OTHERS_LEFT` as ended by the other side. `onCallJoined` now fires when the
  call is joined, before its media connects. `ElementCallConnection` gains `Calling` and `RingNotSent`, for a host
  that switches on it.
- For a host implementing or faking the RTC ports: `MatrixRtcRoom.joinCall(kind)` replaces `joinCall(notify)`
  (`MatrixRtcCallKind.Group` or `Direct`), `MatrixRtcCall.status` reports where the call is and why it ended, and
  `MatrixRtcCallEvent.Ended` and `MediaConnectionDegraded` are gone.
- `call/matrix` requires Matrix Rust SDK `org.matrix.rustcomponents:sdk-android` **26.10.15** (was 26.09.26), for its
  sticky events. Its `WidgetCapabilities` changed binary shape (matrix-rust-sdk #7279), so this library fails at
  runtime on an older SDK and a host on one has to move with it.
- Core: matrix-rust-rtc `0.5.0-rc.5`; a host's Ivy repository must point at the `v0.5.0-rc.5` asset.
  `MatrixRtcCallEvent.ParticipantJoined` and `ParticipantLeft` gain `participantCount` and are raised only for
  changes while we are in the call, for a host consuming or faking them.
- The raised hand (feature-hq 009). `ElementCallController` gains `setHandRaised` and `clearHandRequestFailure`,
  `MatrixRtcCall` gains `raiseHand` and `lowerHand`, `MatrixRtcTile` gains `handRaisedPosition`, and
  `MatrixRtcCallEvent` gains `HandRaised` and `HandLowered`, for a host implementing or faking them.
  `ElementCallScreenState` gains `isHandRaised`, `isHandPending`, `showsRaiseHandControl` and `handRequestFailure`.
- `ElementCallColors` gains `borderRaisedHand`, `bgActionPrimaryRest` and `iconOnSolidPrimary`, defaulted to Compound's
  dark tokens; a host mapping its own palette maps these too.



### What's Changed

✨ Features
* Add a new high quality layer to upstream video (720p) by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/53
* Add sound effects for leave and join in a call by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/54
* Raise hand support by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/55
* Use Compound's bluetooth-output icon for Bluetooth audio by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/56
* Ring the other person when you start a call in a DM by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/57

⚠️ API Changes
* Bump the Rust SDK to 26.10.15 by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/58


**Full Changelog**: https://github.com/element-hq/element-call-android/compare/v0.1.0-rc.7...v0.1.0-rc.8

## 0.1.0-rc.7 - 2026-10-09

- Core: matrix-rust-rtc `0.5.0-rc.2` (backend, room-first API, ranking threshold). A host's Ivy repository over the core's release
  asset (README, "Consuming a release") must point at the `v0.5.0-rc.2` asset. `MatrixRtcEndReason` gains `SlotClosed`.
- `MatrixRtcMediaSession` and `ElementCallController` gain `setRankingThreshold(tiles)`, for a host implementing
  either. `ElementCallOverlay` sets it; a host drawing `ElementCallScreen` without the overlay sets it to 4 itself.
- `ElementCallScreenState` gains `isCameraSwitchAvailable` and `ownTileCorner` (`ElementCallOwnTileCorner`), and
  `CallTileAppearance` gains `FullBleed` and `Floating`, for a host that builds the state or switches over appearances.
- While it is shown, `ElementCallScreen` drives the window's system bars through `WindowInsetsControllerCompat`:
  light status and navigation bar icons, since the call is always dark, and no status bar held sideways. It
  restores the host's appearance and status bar when it goes. A host that sets either itself while the call screen
  is up will fight it.
- `ElementCallScreenState` gains `isStageChromeVisible`; `ElementCallScreenEvent.ToggleFullscreenChrome` is gone.
- The RTC API follows the core's room-first names: `MatrixRtcClient.room()` opens a `MatrixRtcRoom`, whose `joinCall()`
  returns a `MatrixRtcCall` (was `MatrixRtcSession`), whose `connectMedia()` returns a `MatrixRtcMediaSession` (was
  `MatrixRtcCall`). `ElementCallStack.Builder.rtcService` is `rtcClient`. `MatrixRtcTransport` is gone: the join picks it.
- `ElementCallOptions.elementCallCompat` is `membershipFormat`, a `MatrixRtcMembershipFormat` (`CURRENT`, `STICKY2025`,
  `ROOM_STATE`; were `OFF`, `STICKY_EVENTS`, `STATE_EVENTS`).
- `ElementCallMatrixRoom`, for a host implementing it: `stickyEvents()` and `stateEvents()` carry `ElementCallRoomEvent`
  (replacing `ElementCallStickyEvent` and `ElementCallRoomStateEvent`) and must emit the current set first, an empty
  one included. New: `timelineEvents(types)`, `redactions()` and `relations(...)`.
  `ElementCallEventEncryptionInfo.isSenderCrossSigned` is nullable: null when the client cannot say.
- `ElementCallStack.start()` is gone: the core subscribes on its own once a room opens. Drop the call.



### What's Changed

✨ Features
* Double tap tiles to make them fullscreen, pinch to zoom by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/30
* Show | Hide the call chrome on tap and scroll by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/47
* New optimized layout for small calls, 1:1 and less than 5 by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/50
* Control bar: buttons packed in a pill, audio output lit off the earpiece by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/51

🐛 Bugfixes
* Fix: Speaking tile border follows the design, and use the design's rounded corner radius and grid gap by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/48


**Full Changelog**: https://github.com/element-hq/element-call-android/compare/v0.1.0-rc.6...v0.1.0-rc.7

## 0.1.0-rc.6 - 2026-09-29

- `call/matrix` requires Matrix Rust SDK `org.matrix.rustcomponents:sdk-android` **26.09.26** (was 26.09.08), the
  release Element X moved to. Its widget bindings changed binary shape (`WidgetCapabilitiesProvider.acquireCapabilities`
  became `suspend`, `WidgetDriverHandle.send` stopped being one), so this library built against 26.09.08 fails at
  runtime on 26.09.26 and the other way round: a host on 26.09.26 needs this version, and one still on an older SDK
  has to move with it.
- Core: matrix-rust-rtc `0.4.0-rc.1` (the call tile roster, `MediaSession.nextRoster`). A host's Ivy repository over
  the core's release asset (README, "Consuming a release") must point at the `v0.4.0-rc.1` asset.
- A tile's kind is a `MatrixRtcTileKind` - `PERSON` or `SCREEN_SHARE` - not a stream kind: `MatrixRtcTileId.kind`,
  with `videoStreamKind` for the stream a tile draws. `MatrixRtcParticipant.cameraTile()` is `personTile()`.
- `MatrixRtcCall` gains `tiles` and `localState`. A fake or a host transport implementing it must supply both.
  `MatrixRtcTileRef` carries `userId`, so a tile outside the detail window still has a name and an avatar.
- `ElementCallOverlay` takes a nullable controller. Compose it always, with `null` before there is one: switching
  between it and bare content rebuilds the host's content and loses its state.
- `ElementCallSnapshot`: `roster` (every remote tile in rank order, with full records for the declared detail window)
  and `ownTile` added; `tiles` and `spotlightMemberId`/`spotlightTileId` are gone. The spotlight is the layout's
  choice, not the head of the ranking. `activeSpeakerIds` is removed; speaking is `MatrixRtcTile.isSpeaking`.
- `ElementCallController.setDetailWindow` and `MatrixRtcCall.setDetailWindow` (`MatrixRtcDetailWindow(ranks, also)`):
  the layout declares which tiles it needs full records for; a host transport implementing `MatrixRtcCall` must
  supply it. Without a declaration the core sends detail for every tile.
- `MatrixRtcVideoConstraints` gains `isEnabled`, with `live(w, h)`, `Paused` (was `NotVisible`) and `Released`;
  `Released` lets a stream go rather than pausing it.
- The call screen is the spec 003 layout: a two-column 4:3 grid scrolling vertically under a sticky 16:9 spotlight,
  the control bar floating over it in both orientations. There is no spotlight without a hero unless the call has
  more than ten remote members, and a direct message is a grid of two: the full-bleed one-to-one arrangement, its
  `CallLayout`, `CallTileAppearance.FullBleed`/`Thumbnail` and `ElementCallScreenState.spotlightTileId` are gone.
  `CallTile` takes `appearance` (`Grid`/`Spotlight`), `fit` and `showName` in place of `isSpotlight`.
- `rememberElementCallScreenState` takes a `CallSpotlightMemory` (`rememberCallSpotlightMemory()` by default): what
  the spotlight shows survives rotation and minimising, and `ElementCallPictureInPictureContent` and
  `ElementCallFloatingTile` take the same `spotlightId` to show it (`pictureInPictureCandidate`).
- `ElementCallStack.Builder.rtcService(service)` builds the stack over a `MatrixRtcService` of the host's own, or a
  fake, in place of the Rust core.
- Double-tapping a tile fills the stage with it (spec 000): fitted with no cropping, pinch to zoom up to 4x, a single
  tap for the HUD. `ElementCallScreenState` gains `fullscreenTileId` and `isFullscreenChromeVisible`;
  `CallTileAppearance.Fullscreen` and `CallTile`'s `videoTransform` are new; `ElementCallTestTags.EXIT_FULLSCREEN`
  is the HUD's close button, which leaves fullscreen and never the call.
- `ElementCallStageDriver`, provided with `ElementCallStageDriverProvider`, drives the stage the way a finger would
  (scroll, hero switch, fullscreen) for a harness playing layout scenarios; a host never needs one.
- A member sharing their screen is two tiles, the share a hero. Test tags and keys are unchanged
  (`memberId`, `memberId#SCREEN_SHARE`).
- `isScreenSharing` now reflects the screen-share publication rather than what was asked for.
- `MatrixRtcCallEvent.ActiveSpeakers` and `MatrixRtcSpeakingMember` are removed; speaking is `MatrixRtcTile.isSpeaking`.
  Remote audio playback follows the tile roster's order rather than `StreamStarted`/`StreamStopped`, so a lagging
  event consumer can no longer leave anyone silent. `MatrixRtcCall.participants` and `ElementCallSnapshot.participants`
  are read once at connect and no longer kept live; `ElementCallSnapshot.hasVideo` reads the tiles.
- The stats overlay's `NO MIC STREAM` line and `CallTileData.hasMicrophone` are gone; the call layer still logs
  once, at warn, when a member's microphone cannot be opened.
- Receive statistics are per stream and bounded to what is drawn. `MatrixRtcCall.receiveStats` and
  `ElementCallSnapshot.receiveStats` are keyed by `MatrixRtcStreamRef(memberId, kind)` (were member id,
  microphone only), and hold each composed tile's stream plus its member's microphone. The screen declares
  the composed set through `ElementCallController.setComposedTiles`; a host transport implementing
  `MatrixRtcCall` must supply it, and one round trip (`receiveStatsFor`) per second serves the whole set.
  `TileStats` gains `audioStats`.
- `toCallTiles` and `screenShareTileId` are gone; build a `CallTileData` (formerly `CallParticipant`) with `MatrixRtcTile.toCallTileData`.
- Composables renamed: `CallParticipantTile` is `CallTile`, and `ElementCallPictureInPictureView` is
  `ElementCallPictureInPictureContent`. Same parameters.



### What's Changed

✨ Features
* Feat: New grid-layout with hero spotlight when needed by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/29

🐛 Bugfixes
* Minimize a maximized call on back before the host's back handlers by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/31
* Fix: The composer draft of EXA is lost when a call is started by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/32


**Full Changelog**: https://github.com/element-hq/element-call-android/compare/v0.1.0-rc.5...v0.1.0-rc.6

## 0.1.0-rc.5 - 2026-09-25



### What's Changed

🐛 Bugfixes
* bugfix: back should minimize the call by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/26


**Full Changelog**: https://github.com/element-hq/element-call-android/compare/v0.1.0-rc.4...v0.1.0-rc.5

## 0.1.0-rc.4 - 2026-09-24



### What's Changed

🐛 Bugfixes
* Fix: Keys wrongly discarded causing no video or audio. by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/23


**Full Changelog**: https://github.com/element-hq/element-call-android/compare/v0.1.0-rc.3...v0.1.0-rc.4

## 0.1.0-rc.3 - 2026-09-23



### What's Changed

✨ Features
* Add mute and hang up to picture-in-picture by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/15

🐛 Bugfixes
* Fix Picture-in-picture window stays open after the call ends by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/14
* Size the floating tile to the video's aspect ratio by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/17
* Keep the notification's mute button in sync with the call mute state by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/18


**Full Changelog**: https://github.com/element-hq/element-call-android/compare/v0.1.0-rc.2...v0.1.0-rc.3

## 0.1.0-rc.2 - 2026-09-22



### What's Changed

✨ Features
* Add an overflow menu to see the component version by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/9

⚠️ API Changes
* Feat: Make the screen sharing feature opt-in by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/10

🧱 Build
* chore: Bump rust-rtc to 0.3.0-rc.2 by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/11

Others
* Release 0.1.0-rc.1 by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/8


**Full Changelog**: https://github.com/element-hq/element-call-android/compare/v0.1.0-rc.1...v0.1.0-rc.2

## 0.1.0-rc.1 - 2026-09-21

First release, for Element X to integrate behind its `NativeCall` flag. What a host has to know:

- Core: matrix-rust-rtc `0.3.0-rc.1` as `io.element.android:matrix-rtc-android`, resolved from its GitHub release
  through an Ivy repository (README, "Consuming a release"); bindings in `org.matrix.rtc`.
- Element Call compatibility is pinned to the state-event generation; calls ring in that mode.
- Raised hands and reactions are read and dropped until plan 002.
- Screen sharing is opt-in: `ElementCallOptions(isScreenSharingEnabled = true)`, off by default. A host turning it
  on also declares the `mediaProjection` service type and `FOREGROUND_SERVICE_MEDIA_PROJECTION` (README, host
  requirements).



### What's Changed

🧱 Build
* chore: Update to matrix-rust-rtc v0.3.0-rc.1 by @BillCarsonFr in https://github.com/element-hq/element-call-android/pull/5


**Full Changelog**: https://github.com/element-hq/element-call-android/commits/v0.1.0-rc.1


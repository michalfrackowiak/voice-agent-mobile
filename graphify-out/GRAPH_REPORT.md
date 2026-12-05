# Graph Report - voice-agent-mobile  (2026-12-05)

## Corpus Check
- cluster-only mode — file stats not available

## Summary
- 2229 nodes · 6168 edges · 118 communities (50 shown, 68 thin omitted)
- Extraction: 96% EXTRACTED · 4% INFERRED · 0% AMBIGUOUS · INFERRED: 268 edges (avg confidence: 0.73)
- Token cost: 0 input · 0 output

## Graph Freshness
- Built from commit: `94da0f38`
- Run `git rev-parse HEAD` and compare to check if the graph is stale.
- Run `graphify update .` after code changes (no API cost).

## Community Hubs (Navigation)
- Community 0
- Community 1
- Community 2
- Community 3
- Community 4
- Community 5
- Community 6
- Community 7
- Community 8
- Community 9
- Community 10
- Community 11
- Community 12
- Community 13
- Community 14
- Community 15
- Community 16
- Community 17
- Community 18
- Community 19
- Community 20
- Community 21
- Community 22
- Community 23
- Community 24
- Community 25
- Community 26
- Community 27
- Community 28
- Community 29
- Community 30
- Community 31
- Community 32
- Community 33
- Community 34
- Community 35
- Community 36
- Community 37
- Community 38
- Community 39
- Community 41
- Community 42
- Community 43
- Community 44
- Community 45
- Community 46
- Community 47
- Community 48
- Community 49
- Community 50
- Community 51
- Community 52
- Community 53
- Community 54
- Community 55
- Community 56
- Community 57
- Community 58
- Community 59
- Community 60
- Community 62
- Community 63
- Community 65
- Community 66
- Community 67
- Community 68
- Community 69
- Community 70
- Community 71
- Community 72
- Community 73
- Community 74
- Community 75
- Community 76
- Community 79
- Community 80
- Community 81
- Community 82
- Community 83
- Community 84
- Community 85
- Community 86
- Community 87
- Community 88
- Community 89
- Community 90
- Community 91
- Community 92
- Community 94

## God Nodes (most connected - your core abstractions)
1. `PersistenceTest` - 93 edges
2. `BookingSession` - 70 edges
3. `PersistenceSnapshot` - 65 edges
4. `TtsOutputRouter` - 59 edges
5. `BookingTextParserTest` - 56 edges
6. `BookingEntity` - 46 edges
7. `TtsPipelineTest` - 45 edges
8. `BookingRepository` - 43 edges
9. `VoiceAgentApplication` - 41 edges
10. `AdminViewModel` - 38 edges

## Surprising Connections (you probably didn't know these)
- `BookingTextParser` --calls--> `BookingEntityExtractor`  [INFERRED]
  android/app/src/main/kotlin/com/voiceagent/mobile/parser/BookingTextParser.kt → android/app/src/main/kotlin/com/voiceagent/mobile/parser/BookingEntityExtractor.kt
- `BookingTextParser` --calls--> `DateParser`  [INFERRED]
  android/app/src/main/kotlin/com/voiceagent/mobile/parser/BookingTextParser.kt → android/app/src/main/kotlin/com/voiceagent/mobile/parser/DateParser.kt
- `LocalPcmChannel` --calls--> `PendingPcmBuffer`  [INFERRED]
  android/app/src/main/kotlin/com/voiceagent/mobile/audio/LocalPcmChannel.kt → android/app/src/main/kotlin/com/voiceagent/mobile/audio/PendingPcmBuffer.kt
- `RecognitionPipeline` --calls--> `VoskSttEngine`  [INFERRED]
  android/app/src/main/kotlin/com/voiceagent/mobile/speech/RecognitionPipeline.kt → android/app/src/main/kotlin/com/voiceagent/mobile/speech/VoskSttEngine.kt
- `CallAudioBridge` --calls--> `Phase0LocalAgent`  [INFERRED]
  android/app/src/main/kotlin/com/voiceagent/mobile/audio/CallAudioBridge.kt → android/app/src/main/kotlin/com/voiceagent/mobile/audio/Phase0LocalAgent.kt

## Import Cycles
- None detected.

## Communities (118 total, 68 thin omitted)

### Community 0 - "Community 0"
Cohesion: 0.06
Nodes (10): EnglishNumberParser, LanguageDetector, foldText(), MapNumberParser, NumberParser, splitNonNumericHyphens(), PolishNumberParser, TextNormalizer (+2 more)

### Community 1 - "Community 1"
Cohesion: 0.04
Nodes (10): BookingStore, CommitResult, Failed, Rejected, Stored, BookingStore, BookingStore, BookingStore (+2 more)

### Community 2 - "Community 2"
Cohesion: 0.07
Nodes (11): CallRecoveryCodec, CallRecoveryState, CallRecoveryCoordinator, CallRecoverySnapshotStore, CallRecoveryStore, RecoveryCallMatcher, CallRecoveryCoordinatorTest, CallRecoverySnapshotStore (+3 more)

### Community 3 - "Community 3"
Cohesion: 0.05
Nodes (8): AdbManager, PairingService, ShellLauncher, Result, Failed, NeedsWifi, PairingRequired, Running

### Community 4 - "Community 4"
Cohesion: 0.05
Nodes (16): SherpaTtsEngine, SilentTtsEngine, TtsEngine, CountingEngine, TtsEngine, TtsEngine, TtsEngine, FakeEngine (+8 more)

### Community 5 - "Community 5"
Cohesion: 0.08
Nodes (6): BookingRepository, RoomInventoryEntity, RoomInventoryDao, FakeRoomInventoryDao, RecordingBookingDao, StubCallSessionDao

### Community 6 - "Community 6"
Cohesion: 0.15
Nodes (7): BookingEntity, BookingStatusChange, CallSessionRecord, PersistenceSnapshot, RoomInventoryRecord, PersistenceTest, StubBookingDao

### Community 8 - "Community 8"
Cohesion: 0.10
Nodes (5): BookingEntityExtractor, DateParser, ParsedDate, DateRange, DateParserTest

### Community 10 - "Community 10"
Cohesion: 0.14
Nodes (6): BookingPersistenceCoordinator, CallInfo, FakeStore, FakeStore, FakeStore, FakeStore

### Community 11 - "Community 11"
Cohesion: 0.10
Nodes (16): biometricSwitchLabel(), biometricUnlockStatus(), decreaseCapacityLabel(), effectiveBiometricEnabled(), increaseCapacityLabel(), languageOptionLabel(), removeRoomTypeLabel(), sttOptionLabel() (+8 more)

### Community 13 - "Community 13"
Cohesion: 0.09
Nodes (14): BookingCsvExporter, BookingReferenceGenerator, BookingStatusMachine, StatusTransition, BookingRecord, BookingStatus, CANCELLED, CONFIRMED (+6 more)

### Community 14 - "Community 14"
Cohesion: 0.07
Nodes (25): ValidationCode, CONTRADICTORY_INFORMATION, INVALID_ADULT_COUNT, INVALID_CHILD_AGE, INVALID_CHILD_COUNT, INVALID_DATE_ORDER, INVALID_NIGHTS, INVALID_PHONE (+17 more)

### Community 15 - "Community 15"
Cohesion: 0.16
Nodes (15): AdminApp(), BookingsScreen(), ConversationScreen(), DashboardScreen(), DiagnosticsScreen(), HotelProfileScreen(), InventoryScreen(), LanguageScreen() (+7 more)

### Community 16 - "Community 16"
Cohesion: 0.11
Nodes (5): PreferenceValues, AndroidTtsEngine, UtteranceProgressListener, Pending, PreferenceValuesTest

### Community 17 - "Community 17"
Cohesion: 0.14
Nodes (5): AlreadyCommittedException, BookingDao, IllegalStatusTransitionException, NoSuchBookingException, InsufficientCapacityException

### Community 18 - "Community 18"
Cohesion: 0.10
Nodes (5): BookingDatabase, DatabaseRecovery, ErrorSignature, Plan, DatabaseRecoveryTest

### Community 19 - "Community 19"
Cohesion: 0.15
Nodes (15): BookingIntent, CANCELLATION, CHANGE, INFORMATION, NEW_BOOKING, UNKNOWN, ConfirmationAnswer, NO (+7 more)

### Community 20 - "Community 20"
Cohesion: 0.10
Nodes (3): CallSessionDao, CallSessionEntity, RecordingCallSessionDao

### Community 21 - "Community 21"
Cohesion: 0.18
Nodes (4): AudioConstants, PendingPcmBuffer, Frame, PendingPcmBufferTest

### Community 23 - "Community 23"
Cohesion: 0.16
Nodes (5): ConversationPrompts, PhraseKey, TtsLanguages, TtsPhraseCatalog, Entry

### Community 24 - "Community 24"
Cohesion: 0.16
Nodes (5): planCallerPcmDelivery(), planHealthyHelperReroute(), planHealthyHelperTick(), planPcmWrite(), CallAudioBridgeTest

### Community 25 - "Community 25"
Cohesion: 0.14
Nodes (3): PhoneRules, SlotValidator, SlotValidatorTest

### Community 27 - "Community 27"
Cohesion: 0.15
Nodes (3): LanTtsEngine, WavDecoder, LanTtsEngineTest

### Community 28 - "Community 28"
Cohesion: 0.08
Nodes (6): StubBookingDao, StubBookingDao, StubBookingDao, StubBookingDao, StubBookingDao, StubBookingDao

### Community 30 - "Community 30"
Cohesion: 0.17
Nodes (3): CallRegistry, Entry, PendingOutgoing

### Community 32 - "Community 32"
Cohesion: 0.17
Nodes (5): encodeHandshake(), handshakeAccepted(), PcmFraming, Frame, PcmFramingTest

### Community 35 - "Community 35"
Cohesion: 0.15
Nodes (5): VoiceActivityDetector, Event, SpeechEnded, SpeechStarted, VoiceActivityDetectorTest

### Community 36 - "Community 36"
Cohesion: 0.17
Nodes (7): formatMainControlLabels(), InstallAction, installAction(), MainControlLabels, refreshedModelLabel(), syncedPreferenceField(), MainControlLabelsTest

### Community 37 - "Community 37"
Cohesion: 0.19
Nodes (3): withSession(), SpeechModelManager, Status

### Community 38 - "Community 38"
Cohesion: 0.19
Nodes (10): planPlaybackActions(), PlaybackAction, FLUSH, WRITE, PlaybackItem, Clear, Pcm, playbackWriteFailed() (+2 more)

### Community 41 - "Community 41"
Cohesion: 0.12
Nodes (3): BookingStatusHistoryEntity, StubBookingDao, StubBookingDao

### Community 42 - "Community 42"
Cohesion: 0.17
Nodes (4): AdminGuard, PinHasher, AppPreferences, TtsEngineFactory

### Community 44 - "Community 44"
Cohesion: 0.18
Nodes (4): Phase0LocalAgent, testToneFrameAt(), testToneWritePlan(), Phase0LocalAgentTest

### Community 46 - "Community 46"
Cohesion: 0.37
Nodes (5): DtmfSequencer, Target, DtmfSequencerTest, FakeScheduler, FakeTarget

### Community 47 - "Community 47"
Cohesion: 0.15
Nodes (4): BargeInDetector, CacheKey, EngineLanguage, PendingPrompt

### Community 50 - "Community 50"
Cohesion: 0.29
Nodes (3): VoiceAgentEventBus, Listener, VoiceAgentEventBusTest

### Community 51 - "Community 51"
Cohesion: 0.20
Nodes (11): CallCommandController, Result, LocalCallAction, ANSWER, DIAL, DTMF, HANGUP, HOLD (+3 more)

### Community 55 - "Community 55"
Cohesion: 0.33
Nodes (3): UnlockScreen(), PinAttemptPolicy, State

### Community 56 - "Community 56"
Cohesion: 0.20
Nodes (3): LocalCallSessionManager, Listener, Session

### Community 57 - "Community 57"
Cohesion: 0.17
Nodes (3): DiagnosticEntry, DiagnosticsLog, DiagnosticsLogTest

### Community 58 - "Community 58"
Cohesion: 0.25
Nodes (7): AllocationCheck, RoomInventoryAllocator, decodeList(), encodeList(), toBookingEntity(), toEntity(), toRecord()

### Community 63 - "Community 63"
Cohesion: 0.49
Nodes (3): BookingSession, AgentReply, BookingStateMachine

### Community 65 - "Community 65"
Cohesion: 0.27
Nodes (5): Status, READY, SETUP_REQUIRED, STOPPED, ShellClient

### Community 66 - "Community 66"
Cohesion: 0.15
Nodes (9): VoiceAgentEvent, AudioChannelDisconnected, AudioReceived, CallEnded, CallRecovered, CallStarted, CallStateChanged, ResponseGenerated (+1 more)

### Community 68 - "Community 68"
Cohesion: 0.17
Nodes (12): AdminTab, BOOKINGS, CONVERSATION, DASHBOARD, DIAGNOSTICS, INVENTORY, LANGUAGE, MODELS (+4 more)

### Community 69 - "Community 69"
Cohesion: 0.18
Nodes (10): BookingState, COMPLETED, CONFIRMATION, DATES, GREETING, GUEST_DETAILS, GUESTS_AND_ROOMS, HUMAN_TAKEOVER (+2 more)

### Community 72 - "Community 72"
Cohesion: 0.24
Nodes (6): FailurePolicy, MemoryAction, CLEAR_CACHES, NONE, RELEASE_ENGINES, Retry

### Community 73 - "Community 73"
Cohesion: 0.31
Nodes (6): ControlDecision, ACCEPT, ACCEPT_AND_EXIT, controlDecision(), REJECT, ShellControlPolicyTest

### Community 76 - "Community 76"
Cohesion: 0.32
Nodes (5): CallEndTeardown, HealthyHelperTick, planCallEndTeardown(), planPostLaunchRoute(), PostLaunchRouteDecision

### Community 92 - "Community 92"
Cohesion: 0.50
Nodes (4): PcmWriteTarget, BUFFER, DIRECT, DROP

## Knowledge Gaps
- **93 isolated node(s):** `Failed`, `Rejected`, `Stored`, `Failed`, `Rejected` (+88 more)
  These have ≤1 connection - possible missing edges. (Counts symbols only; 367 node(s) total have ≤1 connection when file, concept and rationale nodes are included.)
- **68 thin communities (<3 nodes) omitted from report** — run `graphify query` to explore isolated nodes.

## Suggested Questions
_Questions this graph is uniquely positioned to answer:_

- **Why does `TtsEngine` connect `Community 4` to `Community 9`, `Community 75`, `Community 47`, `Community 16`, `Community 81`, `Community 25`, `Community 27`, `Community 31`?**
  _High betweenness centrality (0.088) - this node is a cross-community bridge._
- **What connects `Failed`, `Rejected`, `Stored` to the rest of the system?**
  _93 weakly-connected nodes found - possible missing edges._
- **Should `Community 0` be split into smaller, more focused modules?**
  _Cohesion score 0.05643513789581205 - nodes in this community are weakly interconnected._
- **Why does `BookingSession` connect `Community 63` to `Community 64`, `Community 1`, `Community 2`, `Community 69`, `Community 5`, `Community 37`, `Community 10`, `Community 45`, `Community 14`, `Community 13`, `Community 19`, `Community 20`, `Community 22`, `Community 23`, `Community 25`, `Community 58`?**
  _High betweenness centrality (0.076) - this node is a cross-community bridge._
- **Should `Community 1` be split into smaller, more focused modules?**
  _Cohesion score 0.0387263339070568 - nodes in this community are weakly interconnected._
- **Why does `VoiceAgentApplication` connect `Community 15` to `Community 1`, `Community 2`, `Community 34`, `Community 5`, `Community 7`, `Community 39`, `Community 9`, `Community 42`, `Community 11`, `Community 10`, `Community 45`, `Community 12`, `Community 78`, `Community 48`, `Community 49`, `Community 18`, `Community 55`, `Community 57`?**
  _High betweenness centrality (0.071) - this node is a cross-community bridge._
- **Should `Community 2` be split into smaller, more focused modules?**
  _Cohesion score 0.07246835443037974 - nodes in this community are weakly interconnected._
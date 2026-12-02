# MindGuard AI — Comprehensive Repository Audit & Implementation Plan

**Audit Date:** 2026-12-02  
**Repository:** `MindGuard Ai`  
**Audit Scope:** Full inspection of Android client (`android/`), Firebase config & security rules (`firestore.rules`, `firebase/`), Firebase Cloud Functions (`functions/`), ML pipeline (`ml/`), and project documentation (`docs/`, `README.md`, `mindguard.md`).

> **Note on Verification:** Static code inspection, Python ML tests (`pytest ml/tests`), and Android JVM unit tests (`.\gradlew testDebugUnitTest`) were executed locally. Behaviors requiring live Firebase deployment, Firebase Emulators, physical/two-device ZegoCloud RTC sessions, Play Integrity App Check, or Android UI instrumentation are explicitly marked **Unverified**.

---

## 1. Current Architecture & Technology Stack

### 1.1 Components Overview
| Layer | Implemented Technology | Evidence |
|---|---|---|
| **Mobile App** | Native Android (Kotlin, XML Views, ViewBinding, Material Components, Navigation Component, Coroutines, LiveData/StateFlow, manual DI via `AppContainer`) | `android/app/build.gradle.kts`, `android/app/src/main/java/com/mindguard/ai/di/AppContainer.kt` |
| **On-Device ML** | ONNX Runtime (`com.microsoft.onnxruntime:onnxruntime-android:1.17.0`), `model_v1.onnx`, 36-item `questions.json`, `FeatureMapper`, `OnnxModelRunner`, `ModelManager` | `android/app/src/main/java/com/mindguard/ai/ml/`, `android/app/src/main/assets/` |
| **ML Training Pipeline** | Python (`scikit-learn` Random Forest export to ONNX, `pytest` contract & pipeline tests) | `ml/src/*.py`, `ml/tests/*.py` |
| **Auth & Database** | Firebase Auth, Cloud Firestore, Firebase Storage, Firebase App Check (Play Integrity) | `android/app/src/main/java/com/mindguard/ai/MindGuardApp.kt`, `android/app/src/main/java/com/mindguard/ai/data/repository/` |
| **Video & Audio RTC** | ZegoCloud Express Video SDK (`im.zego:express-video:3.14.0`) + Firestore signaling on `consultation_sessions` | `android/app/src/main/java/com/mindguard/ai/consultation/zego/ZegoCallManager.kt`, `ConsultationRepository.kt` |
| **Serverless Backend** | Firebase Cloud Functions (Node.js 20, `firebase-functions` v5) — **written in `functions/` but mostly unused by Android client** | `functions/index.js`, `functions/modules/*.js` |

### 1.2 Architecture & Documentation Drift
- `docs/architecture.md`, `docs/requirements.md`, and `functions/modules/consultations.js` refer to **JioCloud SDK**, whereas the implemented Android app uses **ZegoCloud (`im.zego:express-video:3.14.0`)**.
- `functions/modules/notifications.js` sends `click_action: "FLUTTER_NOTIFICATION_CLICK"`, while the app is native Kotlin + XML.
- Two conflicting Firestore rules files exist: root `firestore.rules` (referenced nowhere in `firebase/firebase.json`, overly permissive) and `firebase/firestore.rules` (strict, requires Cloud Functions and custom claims that the Android client currently bypasses).

---

## 2. User Roles & Complete Navigation / Route Map

### 2.1 User Roles (`User.kt`, `firebase/firestore.rules`)
- **`USER` (Patient):** Onboarding, auth, consent, 36-question screening, home dashboard, daily check-in, digital wellbeing, calming zone (breathing/grounding), provider search/filter, slot booking, appointments list, consultation room, chat, Zego call, profile.
- **`PROFESSIONAL` (Doctor/Clinician):** Auth, consent, clinician dashboard (`ProfessionalHomeFragment`), consultations queue (`AppointmentsFragment`), consultation room (`ConsultationRoomFragment`), chat, Zego call, profile.
- **`ADMIN`:** Referenced in `UserRole.ADMIN`, `firebase/firestore.rules`, and `functions/modules/professionals.js` (`verifyProfessional`), with **no UI or admin client flow implemented**.

### 2.2 Navigation Routes (`android/app/src/main/res/navigation/nav_graph.xml`)
- **Start:** `splashFragment` -> `onboardingFragment` | `loginFragment` | `consentFragment` | `homeFragment` (Patient) | `professionalHomeFragment` (Doctor)
- **Auth:** `loginFragment` <-> `registerFragment`, `forgotPasswordFragment`, -> `consentFragment` -> (`homeFragment` | `professionalHomeFragment`)
- **Patient Bottom Nav (`bottom_nav_menu.xml`):**
  - `homeFragment` | `professionalsFragment` | `calmingZoneFragment` | `appointmentsFragment` | `profileFragment`
- **Doctor Bottom Nav (`bottom_nav_professional_menu.xml`):**
  - `professionalHomeFragment` | `appointmentsFragment` | `profileFragment`
- **Patient Flows from `homeFragment`:**
  - `questionnaireFragment` -> `assessmentResultFragment`
  - `dailyCheckInFragment`, `digitalWellbeingFragment`, `calmingZoneFragment` (`breathingFragment`, `groundingFragment`), `professionalsFragment` -> `professionalDetailFragment` -> `bookingFragment` -> `bookingConfirmationFragment`
- **Consultation & Global Call Routes:**
  - `appointmentsFragment` / `professionalHomeFragment` -> `consultationRoomFragment` -> `chatFragment` / `callFragment`
  - Global action `action_global_call` -> `callFragment` (triggered by `MainActivity` `IncomingCallDialog`)

---

## 3. Feature Audit Matrix & Evidence

### 3.1 Authentication, Roles & Security
| Area | Status | Evidence & Finding |
|---|---|---|
| Email/Password Auth & Password Reset | **Partly Working** (runtime Firebase **Unverified**) | `AuthRepositoryImpl` implements register/login/reset/consent. Kotlin compiles and `AuthViewModelTest` passes (mocked), but live Firebase Auth calls were not tested locally. |
| Auth Listener Leak | **Broken** | `AuthRepositoryImpl.kt:43` creates a Firestore `addSnapshotListener` inside `FirebaseAuth.AuthStateListener` into an unused `listenerRegistration` val and never removes it on auth sign-out or `awaitClose`. |
| Role-Based Registration & Verification | **Broken / Insecure** | `AuthRepositoryImpl.kt:109` hardcodes `"isVerified" to true` client-side for newly registered `PROFESSIONAL` accounts, bypassing admin/verification. `RegisterFragment.kt` ignores `etSpecialty` (`fragment_register.xml:261`), never saving doctor specialization. |
| Role Separation & Route Protection | **Partly Working / Gaps** | `MainActivity.kt` swaps bottom nav menus by `UserRole`, and `SplashFragment`/`LoginFragment`/`ConsentFragment` branch correctly. However, fragment destinations (`HomeFragment`, `ProfessionalHomeFragment`, `ProfessionalsFragment`, `QuestionnaireFragment`, `ConsultationRoomFragment`) perform **no role or participant authorization checks**, and `ConsultationRoomFragment.kt:97-102` leaves a production backdoor (`tvSessionLiveBadge.setOnLongClickListener { viewModel.toggleRoleForTesting() }`) allowing a user to switch into doctor call controls! |
| Server / Firestore Security Rules | **Broken / Mismatched** | Root `firestore.rules` grants `allow read: if request.auth != null;` on `users` (exposing all user PII/FCM tokens), `allow write: if request.auth != null;` on `professionals`, `availability`, `consultations`, `consultation_sessions`, `recommendations` (any patient can overwrite any doctor/slot/session), and allows direct `appointments` writes. Meanwhile `firebase/firestore.rules` blocks direct `appointments` & `consultation_sessions` writes (`allow write: if false`) expecting Cloud Functions + custom claims (`token.verified == true`), which the Android app never calls/receives—so deploying `firebase/firestore.rules` would break Android booking and calling! |
| Secrets & Environment Hygiene | **Broken** | `android/app/build.gradle.kts:18-19` embeds literal `zegoAppId` (`352453304`) and `zegoAppSign` (`641dec03...`) as fallback defaults directly in tracked VCS source code. Neither `.env.example` nor `android/local.properties.example` exists. |

### 3.2 Patient & Doctor Dashboards
| Area | Status | Evidence & Finding |
|---|---|---|
| Patient Home Dashboard | **Partly Working** (UI runtime **Unverified**) | `HomeFragment.kt`, `fragment_home.xml`, `WellbeingViewModel.kt`, `WellbeingViewModelFactory.kt` were updated to show latest assessment risk badge, overall score, date, 6 category bars, daily check-in chips + notes, and digital wellbeing summary. Needs unit test coverage for `WellbeingViewModel` assessment loading and schema alignment. |
| Doctor Home Dashboard | **Broken / Incomplete** | `ProfessionalHomeFragment.kt`: (1) loads only in `onViewCreated` (does not refresh in `onResume` or observe realtime updates), (2) `tvCountTodayCalls` counts all `CONFIRMED` appointments regardless of date and ignores `PENDING` appointment requests, (3) leaves XML placeholder text (`"Today • 3:00 PM"` in `tvPatientTimeBadge`, static `"Verified Licensed Mental Health Practitioner"` / `"RCI Licensed..."` instead of real Firestore `professionals/{uid}` data), (4) `btnManageSchedule` (`fragment_professional_home.xml:357`) has **no click listener and no schedule management screen**. |
| Profile Management | **Partly Working** | `ProfileFragment.kt` displays name/email/role and logout, with role-conditional buttons. Missing profile editing (display name, doctor specialty/bio/fee/qualifications) and doctor availability management. |

### 3.3 Appointment Booking & Lifecycle
| Area | Status | Evidence & Finding |
|---|---|---|
| Provider Search & Discovery | **Partly Working (Demo Seeding in Prod Path)** | `ProfessionalRepositoryImpl.kt:133-168` seeds hardcoded `defaultProfessionals` during normal reads when empty and silently creates `professionals` docs from `users` during reads (violating read-only query expectations and bypassing verification). |
| Slot Selection & Atomic Booking | **Broken** | `BookingViewModel.kt:33-37` **swallows `Resource.Error` and returns a fake `Resource.Success("APT-...")`**, deceiving the user when booking fails! `AppointmentRepositoryImpl.bookAppointment()` writes directly to Firestore without a transaction, **does not verify `slot.isBooked == false`**, **does not prevent duplicate bookings or overlapping time conflicts**, and immediately sets `status = CONFIRMED` rather than a request/confirmation lifecycle. |
| Slot Release on Cancel & Reschedule | **Broken** | `AppointmentRepositoryImpl.cancelAppointment()` (`122-141`) never sets `availability/{slotId}` back to `isBooked = false, status = "available"`. `rescheduleAppointment()` (`143-157`) neither checks/reserves the new slot nor frees the old slot, nor updates `consultation_sessions`, and has **no UI**. |
| Doctor Accept / Decline / Reschedule / Complete Actions | **Missing** | Neither `AppointmentsAdapter`, `AppointmentsFragment`, `ProfessionalHomeFragment`, nor `ConsultationRoomFragment` allows a doctor to accept (`PENDING -> CONFIRMED`), decline (`PENDING/CONFIRMED -> CANCELLED` + slot release), reschedule, or cancel an appointment; patients also have no cancel/reschedule UI. |
| Realtime Appointment Updates | **Missing** | `AppointmentRepository.getAppointmentsFlow` exists only for patients (`userId`), has no professional equivalent (`professionalId`), and `AppointmentsViewModel` never collects any Flow—it relies on one-shot `get()` only in `init` and manual refresh button (not even `onResume()`). |
| Cloud Functions Alignment | **Broken / Mismatched** | `functions/modules/appointments.js` writes `startTime`/`endTime`/`consultationType` (lowercase)/`status: "confirmed"` while Android `Appointment.kt` & `AppointmentRepositoryImpl` read/write `scheduledTime`/`mode` (uppercase)/`status: "CONFIRMED"`/`userName`/`professionalName`. Android never calls the Cloud Functions. |
| Firestore Composite Indexes | **Broken / Incomplete** | `firebase/firestore.indexes.json` defines `assessments(userId, completedAt)` and `daily_checkins(userId, date)`, whereas Kotlin queries `.whereEqualTo("userId", ...).orderBy("timestamp", DESC)` on `assessments`, `daily_checkins`, and `digital_wellbeing` (missing index for `digital_wellbeing`, mismatched fields for the others). `consultation_sessions` incoming call queries work only as single-field equality (`callStatus == "CALLING"`). |

### 3.4 Video Consultation & Call History Lifecycle
| Area | Status | Evidence & Finding |
|---|---|---|
| ZegoCloud RTC Integration | **Partly Working** (2-device live media **Unverified**) | `ZegoCallManager.kt` initializes `ZegoExpressEngine`, joins room, publishes/plays streams, manages mic/video/camera/speaker. **Critical gap:** `ZegoCallManager.joinRoom()` immediately sets `isConnected = true` and starts the call timer BEFORE Zego confirms room connection! `onRoomStateChanged` ignores `ZegoRoomStateChangedReason` (no `WAITING`, `CONNECTING`, `CONNECTED`, `RECONNECTING`, `FAILED`, `ENDED` state machine). |
| Room & Session Authorization | **Missing** | `ConsultationRoomFragment`, `CallFragment`, and `ChatFragment` do not verify that `auth.currentUser?.uid` equals `userId` or `professionalId` before rendering room controls or joining Zego rooms. |
| Permissions & Device Errors | **Broken** | `CallFragment.kt:38-48` requests both `CAMERA` and `RECORD_AUDIO` even for voice-only calls, shows `"Camera & Microphone permissions enabled..."` even when **denied**, and calls `startZegoCall()` anyway without handling denial or hardware failures. |
| Call Signaling & Remote Termination | **Broken** | When one participant ends the call (`callStatus = "ENDED"`), `CallFragment.observeSessionEvents()` (`81-86`) only listens for `"DECLINED"`, leaving the remote participant stranded in the room! `ChatFragment.kt:85-102` initiates calls without validating non-empty `receiverUid`. |
| Call Cleanup & Lifecycle State | **Broken / Race-Prone** | `CallFragment.kt` calls `callManager.leaveRoom()` in `terminateCall()` AND again in `onDestroyView()`. `terminateCall()` can fire repeatedly or after `onSaveInstanceState`, risking crashes or overwriting `durationSeconds = 0` to Firestore. |
| Appointment Call Outcome & Timing Persistence | **Broken** | `ConsultationRepositoryImpl.endCall()` writes `startedAt`/`endedAt`/`durationSeconds` ONLY to `consultation_sessions` and **never updates `appointments/{appointmentId}`** (status stays `CONFIRMED`, so completed calls never move to Past History unless manually flipped!). `CallFragment.kt:200` displays hardcoded placeholder `summaryNotes` (`"Patient presented mild-to-moderate emotional tension..."`) in `CallDetailsDialog` instead of real persisted session notes/outcome. |
| Consultation / Call History View | **Partly Working / Missing Details** | `AppointmentsFragment` "Past History" tab reuses `item_appointment_card.xml` and shows neither call duration, call start/end timestamps, call outcome (`COMPLETED`, `DECLINED`, `MISSED`, `CANCELLED`), nor consultation summary notes; clicking past items still opens an active "Enter Consultation Room" CTA. |
| Realtime 1-on-1 Chat | **Partly Working** | `ChatFragment` / `ChatViewModel` stream Firestore `messages`. Bug: `ChatViewModel.sendMessage` both writes to Firestore AND appends a second local `ChatMessage` with a random UUID (`52-62`), causing temporary duplicate bubbles until snapshot arrives. |

### 3.5 Assessment, Wellbeing & Calming Features
| Area | Status | Evidence & Finding |
|---|---|---|
| 36-Question Screening & ONNX ML | **Broken Data Handoff** | ML assets (`questions.json`, `model_v1.onnx`) pass `pytest ml/tests` (5/5). However: (1) `QuestionnaireFragment.kt:156-161` reads `categoryScores["MOOD"]` (uppercase) while `FeatureMapper.kt:34-40` generates `"mood"` (lowercase), causing `AssessmentResultFragment` to display **0%** for all subscales right after completing a test! (2) `AssessmentResultFragment.kt:101-109` routes both "Book Professional" and "Go to Calming Zone" back to `homeFragment` instead of `professionalsFragment` and `calmingZoneFragment`. (3) `OnnxModelRunner.kt:33-45` hardcodes `confidence = 0.85f` instead of inspecting probability output from `results`. |
| Digital Wellbeing Tracking | **Mocked / Static** | `WellbeingViewModel.kt:108-122` returns hardcoded `generateDefaultDigitalWellbeing` (`5h 42m`, `1h 15m` late night, `48` unlocks) whenever Firestore `digital_wellbeing` is empty, without reading Android `UsageStatsManager` (despite `PACKAGE_USAGE_STATS` in `AndroidManifest.xml`) or labeling fallback demo values cleanly. |
| Calming Zone (Breathing & Grounding) | **Confirmed Working (Static Review)** | `CalmingZoneFragment`, `BreathingFragment`, `GroundingFragment` have complete state machines, timers, animations, and crisis helpline (`tel:14416`). No runtime UI verification performed. |
| Push Notifications (FCM) | **Missing Client Handler** | Cloud Function `sendAppointmentReminder` exists (`functions/modules/notifications.js`, queries mismatched `status == "confirmed"` & `startTime`), but Android has no `FirebaseMessagingService` and never calls `AuthRepository.updateFcmToken()`. |

---

## 4. Risks, External Services, Environment & Setup Steps

### 4.1 External Services & Credentials Required
1. **Firebase Project (`android/app/google-services.json`, `firebase/`):**
   - Required for Auth, Firestore, Storage, Cloud Functions, App Check, FCM.
   - Currently `google-services.json` is present locally on disk; Firebase Functions/Rules deployment status in the cloud is **unverified**.
2. **ZegoCloud RTC (`im.zego:express-video:3.14.0`):**
   - Configured via `android/local.properties` (`zego.appId`, `zego.appSign`), exposed to Kotlin via `BuildConfig.ZEGO_APP_ID` / `BuildConfig.ZEGO_APP_SIGN`.
   - **Risk:** `android/app/build.gradle.kts` currently contains hardcoded default credential strings (must be removed and replaced with empty/placeholder fallbacks + `.env.example` / `android/local.properties.example`).

### 4.2 Verification Checks Run
| Check | Command | Outcome | Scope / Notes |
|---|---|---|---|
| Python ML Tests | `py -3.12 -m pytest ml/tests` | **Passed (5/5 in 14.09s)** | Validated `questions.json` 36-item schema alignment, dataset/pipeline, ONNX export. |
| Cloud Functions JS Syntax | `node --check functions/**/*.js` | **Passed (0 errors)** | Verified JavaScript syntax across `index.js` and all 5 modules under `functions/modules/`. |
| Android JVM Unit Tests | `cd android; .\gradlew testDebugUnitTest --no-daemon` | **Passed (33/33 tests)** | `BookingUnitTest` (4), `DataLayerUnitTest` (6), `WellbeingUnitTest` (5), `AssessmentViewModelTest` (6), `AuthViewModelTest` (5), `BookingViewModelTest` (3), `AppointmentsAndConsultationViewModelTest` (3), `WellbeingViewModelTest` (1). Uses MockK mocks for repositories; does **not** exercise live Firebase or Zego SDK. |
| Android Lint | `cd android; .\gradlew lintDebug --no-daemon` | **Passed (0 errors)** | Cleared pre-existing `NewApi` (`themes.xml`) and `UseAppTint` (`fragment_login.xml`) lint errors. |
| Android Debug APK Build | `cd android; .\gradlew assembleDebug --no-daemon` | **Passed** | Compiles Kotlin, databinding, resources, ONNX & Zego SDK bindings into APK. |
| Cloud Functions Unit Tests | `npm test` in `functions/` | **Not runnable / Missing** | `functions/tests/` contains only `.gitkeep`; `functions/node_modules/` not installed. |

---

## 5. Implementation Status: Original Findings vs. Completed Fixes

The following sections summarize what was originally identified in Phase 1 vs. what has now been fixed in Phases 2–3.

### 5.1 Security, Secrets Hygiene & Role Separation
- **Fixed — Zego Secrets Removed from VCS:** Removed hardcoded Zego `appId`/`appSign` fallback strings from `android/app/build.gradle.kts`; added `.env.example` and `android/local.properties.example`; `ZegoCallManager` checks `hasValidCredentials()` before initializing SDK.
- **Fixed — Firestore Rules & Composite Indexes Aligned:** Updated both `firebase/firestore.rules` and root `firestore.rules` for least-privilege access (`users` owner-only & immutable role, `professionals` cannot self-verify, `availability` participant claim/release protection, `appointments` strict participant read/write with `PENDING` create and doctor-only `CONFIRMED`, participant-scoped `consultation_sessions` + immutable `messages`). Updated `firebase/firestore.indexes.json` to index `timestamp DESC` on `assessments`, `daily_checkins`, and `digital_wellbeing`, plus `availability` and `consultation_sessions` call queries. **Note:** Rules and indexes must be deployed via `firebase deploy --only firestore` to apply in cloud.
- **Fixed — Auth Listener Leak, Specialization & Verification Honesty:** Fixed Firestore `ListenerRegistration` cleanup inside `AuthRepositoryImpl.getAuthStateFlow()`; persisted doctor `etSpecialty` during registration in `RegisterFragment`/`AuthViewModel`/`AuthRepositoryImpl`; stopped client-side auto-verification (`isVerified = false`, `status = "pending"`) and fake 5.0 ratings; removed implicit demo seeding from `ProfessionalRepositoryImpl.getProfessionals()`/`getAvailableSlots()`.
- **Fixed — Route Protection & Backdoor Removal:** Removed `toggleRoleForTesting()` from `ConsultationViewModel.kt` and `ConsultationRoomFragment.kt`. Added role & participant guards in `HomeFragment`, `ProfessionalHomeFragment`, `QuestionnaireFragment`, `ConsultationRoomFragment`, `CallFragment`, and `ChatFragment`.

### 5.2 Appointment Lifecycle & Dashboards
- **Fixed — Error Swallowing & Double-Booking Prevention:** Removed fake fallback booking ID on error in `BookingViewModel.kt` so real errors surface. Rewrote `AppointmentRepositoryImpl.bookAppointment()` using an atomic Firestore transaction checking slot availability, past timestamps, duplicate bookings, and overlapping appointment times, initializing requests as `AppointmentStatus.PENDING`.
- **Fixed — Complete Status Transitions & Slot Lifecycle:** Added `acceptAppointment`, `declineAppointment` (releases slot), `completeAppointment`, transactional `cancelAppointment` (releases `availability/{slotId}`), and transactional `rescheduleAppointment` (releases old slot, claims new slot, checks ownership & conflicts).
- **Fixed — Doctor & Patient Actions + Realtime Sync:** Added realtime Firestore Flows (`getAppointmentsFlow` & `getAppointmentsForProfessionalFlow`), `onResume()` refresh, Accept/Decline buttons for doctor `PENDING` requests, Reschedule slot-picker & Cancel actions in `AppointmentsFragment` / `AppointmentsAdapter`.
- **Fixed — Clinician Workspace & Schedule Management:** Updated `ProfessionalHomeFragment` + `fragment_professional_home.xml` with realtime queue binding, real verification badge, real formatted `tvPatientTimeBadge`, and interactive **Schedule Manager** (`btnManageSchedule` lets clinicians create custom 45-min slots via date/time picker and delete unbooked slots).
- **Fixed — Cloud Functions Schema Sync:** Updated `functions/modules/appointments.js`, `consultations.js`, `notifications.js`, and `cleanup.js` to match Android field names (`scheduledTime`, `mode`, `PENDING`/`CONFIRMED`/`CANCELLED`, `zego_room_${appointmentId}`). **Unverified at runtime** until deployed or run in Firebase Emulator.

### 5.3 Video Consultation Lifecycle & Call History
- **Fixed — Explicit Call Connection State Machine:** Refactored `ZegoCallManager.kt` with `CallConnectionState` (`IDLE`, `CONNECTING`, `WAITING_FOR_PEER`, `CONNECTED`, `RECONNECTING`, `FAILED`, `ENDED`) mapped from Zego `onRoomStateChanged`, `onRoomUserUpdate`, `onRoomStreamUpdate`, `onPublisherStateUpdate`, and `onPlayerStateUpdate`. Timer starts only on room/peer connection.
- **Fixed — Permissions, Safe Termination & Persistence:** `CallFragment` requests only needed permissions (`RECORD_AUDIO` mandatory; `CAMERA` for `VIDEO` with explicit audio-only fallback toast on denial), prevents duplicate termination via `AtomicBoolean`, cleans up Zego resources in `onDestroyView`, exits cleanly on remote `ENDED`/`DECLINED`, persists `callStartedAt`/`callEndedAt`/`callDurationSeconds`/`callOutcome`/`consultationSummary` to both `consultation_sessions` and `appointments`, and never marks failed/unconnected calls as `COMPLETED`. Replaced hardcoded fake clinical summary text in `CallDetailsDialog`.
- **Fixed — Consultation History Details & Chat Dedup:** Past tab in `AppointmentsAdapter` renders call outcome, timestamps, duration, and summary notes (with `CallDetailsDialog` modal). Fixed `ChatViewModel` duplicate message bubble bug and added receiver validation in `ChatFragment`.

### 5.4 Screening & Digital Wellbeing
- **Fixed — Assessment Category Key & Action Routing:** Fixed `QuestionnaireFragment.kt` lowercase key lookup (`"mood"`, `"anxiety"`, `"stress"`, `"sleep"`, `"cognitive"`, `"social"`) matching `FeatureMapper.kt`, wired `AssessmentResultFragment` buttons to `professionalsFragment` and `calmingZoneFragment`, and parsed ONNX output probabilities in `OnnxModelRunner.kt`.
- **Fixed — Real Digital Wellbeing Telemetry:** Removed fabricated `5h 42m` default sample data; added `DigitalWellbeingMetric.isEstimatedSample`, real `UsageStatsManager` daily foreground collection when `PACKAGE_USAGE_STATS` is granted, and explicit Usage Access settings prompt when ungranted.

### 5.5 Still Unverified / External Dependencies
1. **Live Firebase Project Execution:** Rules (`firebase/firestore.rules`), composite indexes (`firebase/firestore.indexes.json`), Cloud Functions (`functions/`), and live multi-user Auth/Firestore sync have not been run against a live Firebase project or Firebase Local Emulator Suite here.
2. **Two-Device ZegoCloud Audio/Video Media:** End-to-end audio/video rendering, camera switching, and network reconnection require two physical Android devices or emulators with valid `zego.appId`/`zego.appSign` in `android/local.properties`.
3. **Admin Verification Flow & Push Notifications (FCM):** No Admin UI exists yet to toggle `professionals/{uid}.isVerified = true` / custom claims, and Android does not yet include a `FirebaseMessagingService` subclass to display background FCM push notifications.
4. **Instrumented Android UI Tests:** Espresso / UI Automator tests under `androidTest` were not executed (no emulator/device connected in workspace).


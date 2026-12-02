# 🧠 MindGuard AI

## AI-Integrated Mobile Application for Early Mental Health Risk Detection & Teleconsultation

> MindGuard AI is an AI-integrated Android application designed for preliminary mental-health risk screening, daily behavioral wellbeing tracking, guided self-regulation tools, and secure teleconsultation with mental-health practitioners.

> **Medical Disclaimer:** MindGuard AI provides preliminary risk screening and wellness navigation only. It is **not** a medical diagnosis tool and does not replace evaluation by a qualified healthcare professional.

---

## 📱 UI Showcase

### Patient Application (Early Detection, Self-Care & Booking)

![MindGuard AI Patient App UI Showcase](docs/screenshots/patient_app_ui_showcase.png)

- **01–04 Onboarding & Safety:** Splash routing (`SplashFragment`), Email/Password auth (`LoginFragment`), Role-based Sign Up (`RegisterFragment`), and mandatory Informed Consent with crisis helpline access (`ConsentFragment`).
- **05–06 Screening & Dashboard:** Patient dashboard (`HomeFragment`) surfacing the latest screening score, 6 subscale bars, daily check-in metrics, screen-time telemetry, and the 36-question Likert screening engine (`QuestionnaireFragment`) backed by on-device ONNX Runtime (`model_v1.onnx`).
- **07–09 Calming Zone:** Self-regulation hub (`CalmingZoneFragment`) with animated 4-4-4-4 Box Breathing (`BreathingFragment`), 5-4-3-2-1 Sensory Grounding (`GroundingFragment`), and 24/7 Tele-MANAS / Kiran helpline links.
- **10–14 Care Providers & Consultations:** Practitioner directory search & filter (`ProfessionalsFragment`), slot availability (`ProfessionalDetailFragment`), transactional booking (`BookingFragment`), confirmation (`BookingConfirmationFragment`), and real-time upcoming/history queue (`AppointmentsFragment`).

### Professional / Clinician Application (Queue, Scheduling & Teleconsultation)

![MindGuard AI Clinician App UI Showcase](docs/screenshots/clinician_app_ui_showcase.png)

- **01–04 Clinician Workspace:** Role-gated login/signup (`PROFESSIONAL` role) routing into `ProfessionalHomeFragment` with live credential verification status, upcoming request stats, next patient in queue, and interactive working-hours slot publishing.
- **05–06 Call Queue & History:** Real-time consultation queue (`AppointmentsFragment`) where clinicians accept/decline requests, reschedule slots, enter rooms, and inspect completed call outcomes and durations (`CallDetailsDialog`).
- **07–08 Clinician Profile & Consultation Room:** Practitioner profile editor (`ProfileFragment`), authorized consultation room (`ConsultationRoomFragment`), ZegoCloud HD video/voice calls (`CallFragment`), incoming call alerts (`IncomingCallDialog`), and real-time 1-on-1 Firestore chat (`ChatFragment`).

👉 See **[docs/UI_SHOWCASE.md](docs/UI_SHOWCASE.md)** for full screen-by-screen mapping to Android classes and layouts.

---

## 🏗️ System Architecture & Technology Stack

| Layer | Technology | Purpose |
|---|---|---|
| **Android App** | Kotlin, XML Layouts, ViewBinding, Material 3, Navigation Component, MVVM | Separate Patient and Clinician experiences, role-aware menus, reactive UI |
| **On-Device ML** | ONNX Runtime (`onnxruntime-android:1.17.0`), `model_v1.onnx` | Local <50ms Random Forest risk inference across 36 features (6 categories) |
| **ML Pipeline** | Python 3.12, `scikit-learn`, `skl2onnx`, `pytest` (`ml/`) | Dataset generation, preprocessing, training (`rf_v1.pkl`), ONNX export & parity tests |
| **Database & Auth** | Firebase Auth, Cloud Firestore, Firebase Storage, App Check | Role-based security rules, real-time chat & appointment sync, private PHI isolation |
| **Video & Audio RTC** | ZegoCloud Express Video SDK (`im.zego:express-video:3.14.0`) | Live peer-to-peer / room HD video & audio teleconsultations (`ZegoCallManager`) |
| **Cloud Functions** | Node.js 20 Firebase Cloud Functions (`functions/`) | Transactional appointment APIs, verification workflow, reminders & slot cleanup |

---

## 🔄 Complete Application Flow

```text
User (Patient / Clinician)
  └── Firebase Auth + Informed Consent
        ├── Patient Flow
        │     ├── 36-Question Assessment ──► FeatureMapper ──► ONNX Random Forest ──► Risk & Subscales
        │     ├── Daily Check-In & UsageStats Digital Wellbeing ──► Personalized Recommendations
        │     ├── Calming Zone (Box Breathing 4-4-4-4, 5-4-3-2-1 Grounding, Tele-MANAS 14416)
        │     └── Search Care Providers ──► Select Slot ──► Atomic Request (PENDING)
        │
        └── Clinician Flow
              ├── Manage Working Slots & Availability (`availability/`)
              ├── Accept / Decline / Reschedule Requests (`appointments/`)
              └── Enter Consultation Room ──► ZegoCloud HD Video / Voice Call & Realtime Chat ──► Call History & Duration
```

---

## 📂 Repository Structure

```text
MindGuard Ai/
├── android/                     # Native Kotlin Android project (MVVM + ONNX + ZegoCloud)
│   ├── app/src/main/java/       # UI fragments, ViewModels, repositories, ML runner, ZegoCallManager
│   ├── app/src/main/res/        # Material 3 dark XML layouts, themes, drawables, nav_graph
│   ├── app/src/main/assets/     # Bundled questions.json & model_v1.onnx
│   ├── app/src/test/            # JUnit 4 + MockK unit test suites (33 tests)
│   └── local.properties.example # Template for Android SDK & Zego credentials
├── ml/                          # Python ML training & ONNX export pipeline
│   ├── data/                    # questions.json & processed training CSV
│   ├── models/                  # rf_v1.pkl & exported model_v1.onnx
│   ├── src/                     # schema.py, generate_dataset.py, preprocess.py, train.py, export_onnx.py
│   └── tests/                   # pytest data contract & pipeline tests
├── firebase/                    # Firebase CLI config, Firestore rules, indexes & Storage rules
│   ├── firebase.json
│   ├── firestore.rules
│   ├── firestore.indexes.json
│   └── storage.rules
├── functions/                   # Node.js Firebase Cloud Functions backend
│   ├── index.js
│   └── modules/                 # appointments.js, consultations.js, professionals.js, notifications.js, cleanup.js
├── docs/                        # Architecture, requirements, ML, security, testing & UI showcase docs
│   └── screenshots/             # Patient & Clinician UI showcase PNGs
├── PROJECT_AUDIT.md             # Comprehensive technical audit & verification report
└── .env.example                 # Environment & ZegoCloud credential template
```

---

## ⚙️ Local Setup & Verification

### 1. Environment Configuration
1. Place your Firebase `google-services.json` inside `android/app/`.
2. Copy `android/local.properties.example` to `android/local.properties` and configure:
   ```properties
   sdk.dir=YOUR_ANDROID_SDK_PATH
   zego.appId=YOUR_ZEGO_APP_ID
   zego.appSign=YOUR_ZEGO_APP_SIGN
   ```

### 2. Run Android Tests, Lint & Build
```powershell
cd android
.\gradlew testDebugUnitTest lintDebug assembleDebug
```

### 3. Run Python ML Tests
```powershell
py -3.12 -m pytest ml/tests
```

### 4. Firebase Deployment
- **Firestore Rules & Indexes (Spark/Blaze):**
  ```powershell
  cd firebase
  firebase deploy --only firestore
  ```
- **Cloud Functions (Requires Firebase Blaze Plan):**
  ```powershell
  cd functions; npm install
  cd ../firebase; firebase deploy --only functions
  ```

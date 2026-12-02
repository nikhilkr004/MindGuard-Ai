# MindGuard AI — UI Showcase & Screen-by-Screen Guide

MindGuard AI features **two role-tailored mobile experiences** inside a single Android application (`com.mindguard.ai`), powered by Firebase Auth/Firestore, on-device ONNX Runtime ML inference, and ZegoCloud WebRTC teleconsultation.

---

## 1. Patient Experience (Early Detection & Teleconsultation Navigation)

![MindGuard AI Patient App UI Showcase](screenshots/patient_app_ui_showcase.png)

### Screen Breakdown (Patient Flow: `01` – `14`)

| # | Screen | Fragment & Layout | Key Functionality & Implementation |
|---|---|---|---|
| **01** | **Splash** | `SplashFragment` (`fragment_splash.xml`) | Checks Firebase Auth session & informed consent status; routes users by role (`USER` → `HomeFragment`, `PROFESSIONAL` → `ProfessionalHomeFragment`, new → `OnboardingFragment`). |
| **02** | **Login** | `LoginFragment` (`fragment_login.xml`) | Email/password sign-in via `AuthRepositoryImpl`, password reset navigation (`ForgotPasswordFragment`), and role-aware post-login routing. |
| **03** | **Sign Up** | `RegisterFragment` (`fragment_register.xml`) | Multi-role account creation (`User / Patient` vs `Professional`) with clinician specialization capture (`etSpecialty`). |
| **04** | **Safety & Clinical Disclaimer** | `ConsentFragment` (`fragment_consent.xml`) | Mandatory two-checkbox informed consent clarifying non-diagnostic screening boundaries and surfacing emergency crisis lines (`911`/`988`, `Tele-MANAS 14416`). |
| **05** | **Home Dashboard** | `HomeFragment` (`fragment_home.xml`) | Displays latest ONNX risk screening score, risk badge & 6 category bars, Today's Wellbeing Check-In metrics, Digital Wellbeing summary, Quick Navigation, and personalized recommendations (`WellbeingViewModel`). |
| **06** | **Screening Assessment** | `QuestionnaireFragment` (`fragment_questionnaire.xml`) | Guided 36-question screening grouped across 6 clinical dimensions (`Mood`, `Anxiety`, `Stress`, `Sleep`, `Cognitive`, `Social`) on a 5-point Likert scale (`0–4`), scored locally via `model_v1.onnx`. |
| **07** | **Calming Zone** | `CalmingZoneFragment` (`fragment_calming_zone.xml`) | Self-regulation hub with Guided Box Breathing, 5-4-3-2-1 Sensory Grounding, daily calming affirmations, and one-tap Tele-MANAS / Kiran crisis dialer (`tel:14416`). |
| **08** | **Guided Box Breathing** | `BreathingFragment` (`fragment_breathing.xml`) | Configurable rhythmic cadence (`60 Seconds / 4 Cycles` or `120 Seconds / 8 Cycles`) for autonomic relaxation. |
| **09** | **Breathing In Progress** | `BreathingFragment` (`fragment_breathing.xml`) | Animated radial breathing cue cycling `Inhale (4s) → Hold (4s) → Exhale (4s) → Rest (4s)` with live cycle & countdown timers. |
| **10** | **Care Providers** | `ProfessionalsFragment` (`fragment_professionals.xml`) | Real-time directory search by name/specialty/bio, category filter chips, verification indicator, consultation fee, and practitioner cards (`ProfessionalsAdapter`). |
| **11** | **Practitioner Profile** | `ProfessionalDetailFragment` (`fragment_professional_detail.xml`) | Detailed practitioner qualifications, experience, languages, bio, and open availability slots (`SlotAdapter`) queried from Firestore `availability`. |
| **12** | **Book Consultation** | `BookingFragment` (`fragment_booking.xml`) | Consultation modality selector (**Video**, **Voice Audio**, or **1-on-1 Chat**), optional focus notes, and atomic slot reservation via Firestore transactions (`AppointmentRepositoryImpl`). |
| **13** | **Appointment Confirmed** | `BookingConfirmationFragment` (`fragment_booking_confirmation.xml`) | Booking reference summary displaying provider name, selected mode, scheduled slot time, and direct links to Consultations or Home. |
| **14** | **My Consultations** | `AppointmentsFragment` (`fragment_appointments.xml`) | Real-time synced **Upcoming Sessions** and **Past History** tabs supporting reschedule slot selection, cancellation, room entry (`ConsultationRoomFragment`), and post-call summary inspection. |

---

## 2. Clinician / Professional App Showcase

![MindGuard AI Clinician App UI Showcase](screenshots/clinician_app_ui_showcase.png)

### Screen Breakdown (Clinician Flow: `01` – `08`)

| # | Screen | Fragment & Layout | Key Functionality & Implementation |
|---|---|---|---|
| **01** | **Splash** | `SplashFragment` (`fragment_splash.xml`) | Verifies clinician authentication and consent before routing directly into `ProfessionalHomeFragment`. |
| **02** | **Login** | `LoginFragment` (`fragment_login.xml`) | Authenticated entry point automatically branching to clinician bottom navigation (`bottom_nav_professional_menu.xml`). |
| **03** | **Sign Up** | `RegisterFragment` (`fragment_register.xml`) | Allows practitioners to register with `PROFESSIONAL` role and submit their clinical specialization (`professionals/{uid}`). |
| **04** | **Clinician Dashboard** | `ProfessionalHomeFragment` (`fragment_professional_home.xml`) | Displays credential verification status, upcoming consultation/request metrics, distinct patients under care, **Next Patient in Queue**, one-tap room access, and interactive **Set Working Hours & Slots** manager. |
| **05** | **Call Queue** | `AppointmentsFragment` (`fragment_appointments.xml`) | Clinician queue synced via realtime Firestore listeners; lets doctors **Accept** or **Decline** `PENDING` requests, reschedule, or enter `CONFIRMED` consultation rooms. |
| **06** | **Past History** | `AppointmentsFragment` (`fragment_appointments.xml`) | Historical call & consultation log displaying call outcome (`COMPLETED`, `DECLINED`, `CANCELLED`), call duration, timestamps, and summary details (`CallDetailsDialog`). |
| **07** | **Clinician Profile** | `ProfileFragment` (`fragment_profile.xml`) | Account overview, `CLINICIAN` role badge, editable practitioner profile dialog (title, qualifications, specialty, bio, fee), privacy guarantees, and sign-out control. |
| **08** | **Consultation Room** | `ConsultationRoomFragment` (`fragment_consultation_room.xml`) | Authorized participant room with live status badge, scheduled session info, **Call Patient (ZegoCloud HD Video)** / **Voice Consultation** triggers (`CallFragment`), and **Realtime 1-on-1 Chat** (`ChatFragment`). |

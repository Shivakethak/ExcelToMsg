# ExcelToMsg (Android App)

An Android app (Kotlin + Jetpack Compose) that imports a 2-column **Excel (`.xlsx`)**, **CSV (`.csv`)**, or **Google Sheet** containing **Mobile Number** and **Message**, lets you choose how many rows (or an exact row range / individual checkboxes) to send, and sends the messages to the respective mobile numbers.

## Features
- **Import Excel / CSV**: Pick `.xlsx` or `.csv` files directly from your phone.
- **Import Google Sheets**: Paste any Google Sheet link shared with *"Anyone with the link can view"*.
- **Smart Column Mapping**: Auto-detects `Mobile Number` and `Message` columns (in either column order) with manual swap/dropdown controls.
- **Flexible Row Selection**:
  - **Select first N rows**
  - **Select row range** (`From` – `To`)
  - **Select All / Clear** and individual row checkboxes
- **3 Send Modes**:
  - **Direct SMS** (`SmsManager` using your device SIM, multipart support, configurable delay between messages, Pause/Stop, and per-row Sent/Failed carrier status)
  - **SMS App** (opens your default SMS app pre-filled row by row)
  - **WhatsApp** (opens WhatsApp chat pre-filled row by row)

---

## How to Get the Downloadable `.apk`

### Option 1: Automatic Downloadable APK via GitHub Actions (No Android Studio needed)
1. Push this folder to a GitHub repository (on `main` or `master`).
2. Open the **Actions** tab in your GitHub repository.
3. Click the **Build Android APK** workflow run (or click **Run workflow**).
4. Download the **`ExcelToMsg-debug-apk`** artifact (`app-debug.apk`) and install it on your Android phone.

### Option 2: Build Locally in Android Studio or Gradle
1. Open `c:\Users\shivakethak\Desktop\ExcelToMsg` in **Android Studio** (Hedgehog / Ladybug or newer) and let Gradle sync.
2. Click **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
3. The generated APK will be at:
   `app/build/outputs/apk/debug/app-debug.apk`

Or from the command line (with JDK 17 + Android SDK + Gradle 8.9):
```bash
gradle assembleDebug
```

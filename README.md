# Pulse: WHOOP-style dashboard for a TicWatch Pro 5

```
android/          Gradle project, five modules:
  core/           models, scoring, insights, deep-dive analysis, snapshot JSON, phone⇄tablet pair link
  ui/             shared Compose screens (overview, tablet overview, trends, deep dives, chat)
  app/            phone app: Health Connect + Mobvoi + companion, Qwen, serves tablet, pushes to watch
  tablet/         Pulse Tab (app.vitals.pulse.tab): pulls from the phone by pair code, Claude-only coach
  wear/           Wear OS app (same id as phone): three rings, today's stats, 7-day trends
engine/engine.py  Python reference of the scoring engine (same maths as android/.../engine/Scoring.kt)
server/companion.py  Laptop companion: Mobvoi export + Claude answers, on localhost and the Tailscale IP, port 8787
data/raw/         your Mobvoi web-dashboard export (not in git: personal health data)
models/           Qwen2.5-1.5B-Instruct q8 (.task) for on-device answers (not in git; litert-community on Hugging Face)
Pulse.apk         Phone build · Pulse-tablet.apk · Pulse-wear.apk (all signed with the debug key)
```

## Data sources (merged in the app)
| Source | Needs | Gives |
|---|---|---|
| Health Connect | one-time "Grant access" in Sources | HR, sleep stages, SpO2, steps, workouts, calories (written by the Mobvoi app) |
| Mobvoi cloud | sign in inside the app with Mobvoi email/phone (Google login is blocked in WebViews) | stress (HRV-based), skin temp, breathing rate |
| Laptop companion | laptop on, Tailscale on phone, `python3 server/companion.py` | the dashboard export above, plus Claude answers |

Over USB without Tailscale: `adb reverse tcp:8787 tcp:8787` (the app falls back to 127.0.0.1:8787).

## Phone → watch / tablet
- Watch: the phone puts the last 8 scored days on the Wear Data Layer (`/pulse/week`) after every refresh;
  the watch asks for a refresh (`/pulse/refresh`) when opened. Both apps must be `app.vitals.pulse`, same key.
- Tablet: Sources › Pair a tablet on the phone shows a 6-digit code; the tablet finds the phone by UDP 47861
  (same Wi-Fi) or takes its address (Tailscale), pairs over TCP 47862, then pulls signed (HMAC) snapshots.
  While a tablet is paired the phone runs a quiet foreground service and re-reads sources every 30 min.

## Build / install
Set your laptop's companion address once, outside the repo, in `~/.gradle/gradle.properties`:
`pulseCompanion=http://<laptop-tailscale-ip>:8787` (defaults to `http://127.0.0.1:8787`, i.e. USB + `adb reverse`).
The companion has no auth of its own: it binds only to localhost and the Tailscale address, so only your tailnet can reach it.
```
cd android && JAVA_HOME=~/.local/share/jdk17 ./gradlew assembleRelease -Dorg.gradle.java.installations.paths=$HOME/.local/share/jdk17
adb install -r app/build/outputs/apk/release/app-release.apk          # phone
adb install -r tablet/build/outputs/apk/release/tablet-release.apk    # tablet
adb -s <watch> install -r wear/build/outputs/apk/release/wear-release.apk
adb push models/qwen2.5-1.5b-q8.task /sdcard/Android/data/app.vitals.pulse/files/
```

## Scoring
See docs/SCORING.md.

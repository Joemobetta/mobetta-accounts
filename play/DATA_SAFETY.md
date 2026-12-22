# Google Play Data safety answers

Open Play Console > your app > Policy and programmes > App content > Data safety.
These answers match the app code and the privacy policy at
https://joemobetta.github.io/mobetta-accounts/privacy.html.

## Data collection and security

| Question | Answer |
| --- | --- |
| Does your app collect or share any of the required user data types? | **No** |
| Is all of the user data collected by your app encrypted in transit? | Not applicable (no data is collected) |
| Do you provide a way for users to request that their data is deleted? | Not applicable. The app collects no data. Users delete clones in the app with **Remove**, or delete all app data by uninstalling the app. |

When the first answer is **No**, Play skips the data type pages. Do not tick any
data type.

Why this is true:

- The host app has no account, no server and no network code.
- The engine crash-log uploader and the play-integrity proxy are disabled in
  `scripts/prepare_engine.py`.
- No ads, analytics, tracking or crash-reporting SDK is included.
- Clones and clone data stay in the app's private storage on the phone.
- Cloned apps are third-party apps. Their own data practices belong to those
  apps under their own policies. The app does not send their data anywhere on
  its own.

## Other App content declarations (same menu)

| Section | Answer |
| --- | --- |
| Privacy policy | `https://joemobetta.github.io/mobetta-accounts/privacy.html` |
| App access | All functionality is available without a special login. (Users sign in inside their own cloned apps.) |
| Ads | **No**, the app contains no ads. |
| Content rating | Complete the questionnaire. Expected result: Everyone / 3+ or Teen, no violence, no sexual content, no gambling, no user-generated content. |
| Target audience | 13+ (or 18+ if you prefer). The app is not for children. |
| Financial features | None. The app itself does not offer financial products. |
| Health | None. |
| Government | None. |
| News | None. |
| Data deletion | No data is collected. Explain in the notes that users remove clones in the app or uninstall it. |
| Foreground service (`specialUse`) | Declare: keeps cloned app processes and the container service running while the user uses clones. The service shows a notification. |
| `QUERY_ALL_PACKAGES` | Core feature: the app must list installed apps so the user can choose one to clone. Explain that the list is used only on the phone and is not sent anywhere. |
| `SYSTEM_ALERT_WINDOW` | Used by the container to show permission and overlay screens for cloned apps. |
| Sensitive permissions | No SMS, call log, contacts reading for the host UI, all-files access or install-packages permission is declared. Location, camera, microphone, storage and contacts are declared only so cloned apps can request them. |

# PAI Android

Native Android preview of Practical Assistant Inside. The desktop project remains separate.

## Included

- Animated geometric avatar and status display
- Text input and device speech recognition through the installed speech app
- Optional spoken replies using Android text-to-speech
- Local conversation history and notes
- Local commands: `help`, `time`, `date`, `note: your text`, and `notes`

This preview does not connect to Gemini or provide continuous live voice. Speech recognition availability and network requirements depend on the device's speech provider. AI conversation, camera assistance and a production release are future work.

## Build on Windows

Install a JDK (17 recommended) and Android SDK platform 35 and build tools 35.0.0. Android Studio's SDK Manager can install the SDK components. Set `ANDROID_HOME` to the SDK directory and ensure `java`, `javac`, `jar` and `keytool` are on PATH.

From this folder run

```powershell
.\build.ps1
```

Or pass the SDK directory with `-SdkRoot`. The resulting development APK is `build/PAI-Mobile-dev.apk`. Transfer it to your own Android device for testing and follow the device's installation prompts.

The script uses a local development signing key in `%USERPROFILE%\.pai-mobile-tools`. Preserve it for updates to your test installation. Public distribution needs a dedicated release process and the applicable Android developer verification requirements.

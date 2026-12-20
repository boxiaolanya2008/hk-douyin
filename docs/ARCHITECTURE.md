# Architecture

## Process model

```
┌─────────────────────────────┐        ContentResolver.call()        ┌──────────────────────────────┐
│  Module app process         │ ◄─────────────────────────────────── │  Douyin process              │
│  com.boxiaolanya2008.douyin │                                      │  com.ss.android.ugc.aweme    │
│                             │                                      │                              │
│  MainActivity (Compose)     │                                      │  XposedInit (LSPosed)        │
│    └─ ModuleConfig (prefs)  │                                      │    └─ RemoteConfig           │
│  ConfigProvider (exported)  │ ────── getConfig Bundle ──────────►  │         ├─ NoWatermarkHook    │
│                             │                                      │         ├─ AntiRecallHook     │
└─────────────────────────────┘                                      │         └─ AdBlockHook        │
                                                                     └──────────────────────────────┘
```

- The UI writes booleans to SharedPreferences `hk_douyin_config`.
- `ConfigProvider` (`authority = com.boxiaolanya2008.douyin.config`) exposes `getConfig` (returns 3 booleans) and `setConfig` (only accepted when `callingPackage == module package`).
- In the hooked process `RemoteConfig.load(context)` calls the provider; any failure falls back to `ModuleConfig.DEFAULTS` (all enabled).

## Xposed lifecycle

1. `XposedInit.initZygote` — logs module version/path.
2. `XposedInit.handleLoadPackage` — ignores any package other than `com.ss.android.ugc.aweme`.
3. Hooks `Application.attach(Context)`; after it returns, reads config and installs each enabled hook group independently inside `runCatching`.
4. Each hook logs through `HookLog` (logcat tag `HkDouyin` + `XposedBridge.log`).

## Threading / safety

- All hooks use `XC_MethodHook` (`beforeHookedMethod` / `afterHookedMethod`); exceptions inside callbacks are caught so Douyin cannot crash because of the module.
- Reflection on obfuscated model fields walks the superclass chain and tolerates missing fields.
- Log spam from frequently-called methods (`getAd`, `isRecalled`, recall save handler) is throttled to one line per 1–1.5 s.

## Build configuration

- `compileOnly(de.robv.android.xposed:api:82)` — never packaged into the APK (provided by LSPosed).
- `buildConfig = true` for `BuildConfig.VERSION_NAME` shown in the UI/logs.
- R8 keep rules in `app/src/main/keepRules/rules.keep` for `xposed.**` and `config.**`.

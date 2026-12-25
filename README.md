# HyperOS FCM Live (Continued)

> This fork continues the original project [Howard20181/HyperOS_FCM_Live](https://github.com/Howard20181/HyperOS_FCM_Live).

Headless LSPosed module (`libxposed` API 101–102, no UI required) that removes HyperOS restrictions on Google FCM/GCM connections, prevents Greeze from freezing Google Play Services (`com.google.android.gms`) with the screen off, and keeps FCM-capable apps from being silently force-stopped — automatically applying to every FCM app without manual per-app toggling.

Enabling this module may slightly increase system power consumption.

## What's Fixed in v1.5.0 (HyperOS 4 / Android 17)

Verified on Redmi `zorn` (`24117RK2CC`), HyperOS `OS4.0.5.0.XOKCNXM` (CN), Android 17 (SDK 37), PowerKeeper `4.2.00`, LSPosed `v2.2.2` (API 102):

- **PowerKeeper 4.2.00 compatibility**: Skips removed legacy `NetdExecutor.initGmsChain` / `GmsObserver` methods and hooks the new `GmsObserver.updateFrameworkGmsNetStatus(boolean)` (forcing `false`). Keeps `GlobalFeatureConfigureHelper.getDozeWhiteListApps`.
- **GreezeManagerService**: Supports 0-arg `triggerGMSLimitAction()` (skips execution and sets `mGmsLimitEnabled = false`), hooks `updateGmsNetStatus(boolean)` (default was `true`, now forced `false`), initializes both flags to `false` in constructors, and expands screen-off `isAllowBroadcast` allowlist to `com.google.android.gms.gcm.*`, `com.google.android.intent.action.GCM*`, and `android.net.conn.CONNECTIVITY_CHANGE` for GMS.
- **AurogonImmobulusMode**: Blocks `triggerQuickFreezeAction(int)` and `removeAurogonAllowList(String)` for `com.google.android.gms` (closes the `thawUid` → `triggerQuickFreeze(5000)` → `quick freeze` loop on both user `0` and Dual App user `999`).
- **ListAppsManager**: Supports static `SYSTEM_BLACK_LIST` / `USE_DATA_WHITE_LIST` (plus legacy field names) and mutates static lists immediately on hook so hot reload takes effect right away.
- **DomesticPolicyManager / InternationalPolicyManager**: Scopes `DomesticPolicyManager.deferBroadcast` bypass to FCM/GCM actions only; keeps optional `InternationalPolicyManager.isPushApp` hook for Global ROM compatibility.
- **ProcessManagerService & ProcessPolicy**: Prevents background cleaners from force-stopping FCM-capable apps via `ProcessManagerService#isForceStopEnable` (with `ProcessCleanerBase` fallback), and returns a mutable whitelist copy in `ProcessPolicy.getWhiteList`.
- **ActivityManagerService**: Raises temporary allowlist duration on `com.google.android.c2dm.intent.RECEIVE` from `2s` to `20s` and preserves `FLAG_INCLUDE_STOPPED_PACKAGES`.
- **Hot reload & hook IDs**: Pure Java (no Kotlin / `sun.misc.Unsafe`), unique LSPosed API 102 hook IDs via `Executable.toGenericString()`, and `Pair` saved state for hot reload.

## Scope & Usage

1. Install the APK from [Releases](https://github.com/HiwaYoshihiro/HyperOS_FCM_Live/releases) (built by GitHub Actions CI).
2. Enable **Fix HyperOS FCM reconnection** in LSPosed Manager (`staticScope=true` automatically selects `system` and `com.miui.powerkeeper`).
3. Reboot once after enabling for the first time.

## 中文说明

本项目继续维护自原作者仓库 [Howard20181/HyperOS_FCM_Live](https://github.com/Howard20181/HyperOS_FCM_Live)。去除澎湃系统（含 HyperOS 4 / Android 17 / PowerKeeper 4.2.00）对谷歌推送连接相关广播及 GMS 后台保活的限制，避免息屏冻结 GMS 和静默强停 FCM 应用。启用模块后，系统耗电可能会略微增加。

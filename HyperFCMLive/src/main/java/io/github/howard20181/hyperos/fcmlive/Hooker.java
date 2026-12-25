package io.github.howard20181.hyperos.fcmlive;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerExemptionManager;
import android.util.Log;
import android.util.Pair;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;

import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.github.libxposed.api.XposedModule;

@SuppressLint("PrivateApi")
public class Hooker extends XposedModule {
    private static final String TAG = "HyperGreeze";
    private static final List<String> CN_DEFER_BROADCAST = Arrays.asList(
            "com.google.android.intent.action.GCM_RECONNECT",
            "com.google.android.gcm.DISCONNECTED",
            "com.google.android.gcm.CONNECTED",
            "com.google.android.gms.gcm.HEARTBEAT_ALARM"
    );
    private static final String ACTION_REMOTE_INTENT = "com.google.android.c2dm.intent.RECEIVE";
    private static final String ACTION_CONNECTIVITY_CHANGE = "android.net.conn.CONNECTIVITY_CHANGE";
    private static final String GMS_PACKAGE_NAME = "com.google.android.gms";
    private static final String GMS_PERSISTENT_PROCESS_NAME = "com.google.android.gms.persistent";
    private static final String GMS_PROCESS_PREFIX = GMS_PACKAGE_NAME + ":";
    private static final long FCM_TEMP_ALLOWLIST_DURATION_MS = 20_000L;
    private static final int FORCE_STOP_POLICY_USER_DEFINED = 13;

    private Pair<String, ClassLoader> param;
    private final Set<String> hookedIds = new HashSet<>();

    private HookBuilder hookE(Executable executable) {
        var builder = hook(executable);
        if (getApiVersion() >= 102) {
            var id = executable.toGenericString();
            builder.setId(id);
            hookedIds.add(id);
        }
        return builder;
    }

    private static boolean isGmsTarget(String name) {
        return GMS_PACKAGE_NAME.equals(name)
                || GMS_PERSISTENT_PROCESS_NAME.equals(name)
                || (name != null && name.startsWith(GMS_PROCESS_PREFIX));
    }

    private static boolean isGmsAllowedBroadcastAction(String action) {
        return CN_DEFER_BROADCAST.contains(action)
                || ACTION_REMOTE_INTENT.equals(action)
                || action.startsWith("com.google.android.gms.gcm.")
                || action.startsWith("com.google.android.intent.action.GCM")
                || ACTION_CONNECTIVITY_CHANGE.equals(action);
    }

    private static boolean isSystemApp(ApplicationInfo info) {
        return (info.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
    }

    private static Field findDeclaredField(Class<?> clazz, String... candidates) {
        for (String name : candidates) {
            try {
                var field = clazz.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }

    private static boolean trySetBooleanField(Object target, Field field, boolean value) {
        if (field == null) return false;
        try {
            field.setBoolean(Modifier.isStatic(field.getModifiers()) ? null : target, value);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void runHook(String name, ThrowingRunnable action) {
        try {
            action.run();
        } catch (ClassNotFoundException e) {
            log(Log.INFO, TAG, name + " class absent on this ROM; skipped");
        } catch (Throwable tr) {
            log(Log.ERROR, TAG, "Failed to hook " + name, tr);
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Throwable;
    }

    @Override
    public void onSystemServerStarting(@NonNull SystemServerStartingParam param) {
        var classLoader = param.getClassLoader();
        this.param = Pair.create("system", classLoader);
        try {
            hookSystemServer(classLoader);
        } catch (Throwable tr) {
            log(Log.ERROR, TAG, "Failed to hook SystemServer", tr);
        }
    }

    private void hookSystemServer(ClassLoader classLoader) {
        runHook("GreezeManagerService", () -> hookGreezeManagerService(classLoader));
        runHook("AurogonImmobulusMode", () -> hookAurogonImmobulusMode(classLoader));
        runHook("DomesticPolicyManager", () -> hookDomesticPolicyManager(classLoader));
        runHook("InternationalPolicyManager", () -> hookInternationalPolicyManager(classLoader));
        runHook("ListAppsManager", () -> hookListAppsManager(classLoader));
        runHook("BroadcastQueueModernStubImpl", () -> hookBroadcastQueueModernStubImpl(classLoader));
        runHook("ProcessPolicy", () -> hookProcessPolicy(classLoader));
        runHook("ProcessManagerService", () -> hookProcessManagerService(classLoader));
        runHook("AwareResourceControl", () -> hookAwareResourceControl(classLoader));
        runHook("ActivityManagerService", () -> hookActivityManagerService(classLoader));
    }

    @Override
    public void onPackageReady(@NonNull PackageReadyParam param) {
        if (!param.isFirstPackage()) return;
        var packageName = param.getPackageName();
        var classLoader = param.getClassLoader();
        this.param = Pair.create(packageName, classLoader);
        try {
            hookPackage(packageName, classLoader);
        } catch (Throwable tr) {
            log(Log.ERROR, TAG, "Failed to hook package " + packageName, tr);
        }
    }

    private void hookPackage(String packageName, ClassLoader classLoader) {
        if ("com.miui.powerkeeper".equals(packageName)) {
            runHook("GmsObserver", () -> hookGmsObserver(classLoader));
            runHook("GlobalFeatureConfigureHelper", () -> hookGlobalFeatureConfigureHelper(classLoader));
        }
    }

    @Override
    public boolean onHotReloading(@NonNull HotReloadingParam param) {
        param.setSavedInstanceState(this.param);
        return true;
    }

    @Override
    public void onHotReloaded(@NonNull HotReloadedParam param) {
        hookedIds.clear();
        var isSystemServer = param.isSystemServer();
        if (param.getSavedInstanceState() instanceof Pair<?, ?> pair
                && pair.first instanceof String packageName
                && pair.second instanceof ClassLoader classLoader) {
            this.param = Pair.create(packageName, classLoader);
            try {
                if (isSystemServer) {
                    hookSystemServer(classLoader);
                } else {
                    hookPackage(packageName, classLoader);
                }
            } catch (Throwable tr) {
                log(Log.ERROR, TAG, "Hot reload failed", tr);
            }
        }
        param.getOldHookHandles().forEach(h -> {
            if (!hookedIds.contains(h.getId())) {
                h.unhook();
            }
        });
    }

    private void hookGreezeManagerService(ClassLoader classLoader) throws ClassNotFoundException {
        var serviceClass = classLoader.loadClass("com.miui.server.greeze.GreezeManagerService");

        Method uidLookup = null;
        try {
            uidLookup = serviceClass.getDeclaredMethod("getPackageNameFromUid", int.class);
            uidLookup.setAccessible(true);
        } catch (NoSuchMethodException ignored) {
            log(Log.INFO, TAG, "GreezeManagerService.getPackageNameFromUid absent; using callee process name");
        }
        final var finalUidLookup = uidLookup;

        try {
            var isAllowBroadcastMethod = serviceClass.getDeclaredMethod(
                    "isAllowBroadcast", int.class, String.class, int.class, String.class, String.class);
            hookE(isAllowBroadcastMethod).intercept(chain -> {
                String calleePkgName = chain.getArg(3) instanceof String s ? s : null;
                if (finalUidLookup != null && chain.getArg(2) instanceof Integer calleeUid) {
                    try {
                        if (getInvoker(finalUidLookup).invoke(chain.getThisObject(), calleeUid) instanceof String resolved) {
                            calleePkgName = resolved;
                        }
                    } catch (Throwable t) {
                        log(Log.WARN, TAG, "GreezeManagerService.getPackageNameFromUid failed; retaining fallback", t);
                    }
                }
                if (chain.getArg(4) instanceof String action
                        && ((chain.getArg(1) instanceof String callerPkgName
                        && GMS_PACKAGE_NAME.equals(callerPkgName)
                        && ACTION_REMOTE_INTENT.equals(action))
                        || (isGmsTarget(calleePkgName) && isGmsAllowedBroadcastAction(action)))) {
                    return true;
                }
                return chain.proceed();
            });
            deoptimize(isAllowBroadcastMethod);
            log(Log.INFO, TAG, "Hooked GreezeManagerService.isAllowBroadcast");
        } catch (NoSuchMethodException ignored) {
            log(Log.INFO, TAG, "GreezeManagerService.isAllowBroadcast absent; skipped");
        }

        try {
            var deferBroadcastForMiuiMethod = serviceClass.getDeclaredMethod("deferBroadcastForMiui", String.class);
            hookE(deferBroadcastForMiuiMethod).intercept(chain -> {
                if (chain.getArg(0) instanceof String action
                        && (CN_DEFER_BROADCAST.contains(action) || ACTION_REMOTE_INTENT.equals(action))) {
                    return false;
                }
                return chain.proceed();
            });
            deoptimize(deferBroadcastForMiuiMethod);
            log(Log.INFO, TAG, "Hooked GreezeManagerService.deferBroadcastForMiui");
        } catch (NoSuchMethodException ignored) {
            log(Log.INFO, TAG, "GreezeManagerService.deferBroadcastForMiui absent; skipped");
        }

        final var gmsLimitEnabledField = findDeclaredField(serviceClass, "mGmsLimitEnabled");
        final var gmsNetStatusField = findDeclaredField(serviceClass, "mGmsNetStatus");

        if (gmsLimitEnabledField != null || gmsNetStatusField != null) {
            for (var constructor : serviceClass.getDeclaredConstructors()) {
                hookE(constructor).intercept(chain -> {
                    try {
                        return chain.proceed();
                    } finally {
                        trySetBooleanField(chain.getThisObject(), gmsLimitEnabledField, false);
                        trySetBooleanField(chain.getThisObject(), gmsNetStatusField, false);
                    }
                });
                deoptimize(constructor);
            }
            log(Log.INFO, TAG, "Hooked GreezeManagerService constructors (init GMS flags false)");
        }

        Method triggerMethod = null;
        try {
            triggerMethod = serviceClass.getDeclaredMethod("triggerGMSLimitAction", boolean.class);
        } catch (NoSuchMethodException ignored) {
            try {
                triggerMethod = serviceClass.getDeclaredMethod("triggerGMSLimitAction");
            } catch (NoSuchMethodException ignoredAgain) {
                log(Log.INFO, TAG, "GreezeManagerService.triggerGMSLimitAction absent; skipped");
            }
        }
        if (triggerMethod != null) {
            hookE(triggerMethod).intercept(chain -> {
                if (!chain.getArgs().isEmpty()) {
                    var args = chain.getArgs().toArray();
                    args[0] = false;
                    return chain.proceed(args);
                }
                trySetBooleanField(chain.getThisObject(), gmsLimitEnabledField, false);
                return null;
            });
            deoptimize(triggerMethod);
            log(Log.INFO, TAG, "Hooked GreezeManagerService.triggerGMSLimitAction");
        }

        try {
            var updateGmsNetStatusMethod = serviceClass.getDeclaredMethod("updateGmsNetStatus", boolean.class);
            hookE(updateGmsNetStatusMethod).intercept(chain -> {
                var args = chain.getArgs().toArray();
                args[0] = false;
                return chain.proceed(args);
            });
            deoptimize(updateGmsNetStatusMethod);
            log(Log.INFO, TAG, "Hooked GreezeManagerService.updateGmsNetStatus");
        } catch (NoSuchMethodException ignored) {
            log(Log.INFO, TAG, "GreezeManagerService.updateGmsNetStatus absent; skipped");
        }
    }

    private void hookAurogonImmobulusMode(ClassLoader classLoader) throws ClassNotFoundException {
        var immobulusClass = classLoader.loadClass("com.miui.server.greeze.AurogonImmobulusMode");

        Method getAppInfoMethod = null;
        try {
            getAppInfoMethod = immobulusClass.getDeclaredMethod("getAurogonAppInfo", int.class);
            getAppInfoMethod.setAccessible(true);
        } catch (NoSuchMethodException ignored) {
        }
        Method getPkgFromUidMethod = null;
        try {
            getPkgFromUidMethod = immobulusClass.getDeclaredMethod("getPackageNameFromUid", int.class);
            getPkgFromUidMethod.setAccessible(true);
        } catch (NoSuchMethodException ignored) {
        }
        Field appInfoPkgField = null;
        try {
            var appInfoClass = classLoader.loadClass("com.miui.server.greeze.AurogonAppInfo");
            appInfoPkgField = findDeclaredField(appInfoClass, "mPackageName");
        } catch (ClassNotFoundException ignored) {
        }

        final var finalGetAppInfo = getAppInfoMethod;
        final var finalGetPkgFromUid = getPkgFromUidMethod;
        final var finalAppInfoPkgField = appInfoPkgField;

        try {
            var triggerQuickFreezeActionMethod = immobulusClass.getDeclaredMethod("triggerQuickFreezeAction", int.class);
            hookE(triggerQuickFreezeActionMethod).intercept(chain -> {
                if (chain.getArg(0) instanceof Integer uid) {
                    String pkg = null;
                    try {
                        if (finalGetAppInfo != null && finalAppInfoPkgField != null) {
                            var info = getInvoker(finalGetAppInfo).invoke(chain.getThisObject(), uid);
                            if (info != null && finalAppInfoPkgField.get(info) instanceof String resolved) {
                                pkg = resolved;
                            }
                        }
                        if (pkg == null && finalGetPkgFromUid != null) {
                            if (getInvoker(finalGetPkgFromUid).invoke(chain.getThisObject(), uid) instanceof String resolved) {
                                pkg = resolved;
                            }
                        }
                    } catch (Throwable t) {
                        log(Log.WARN, TAG, "AurogonImmobulusMode pkg lookup failed for uid=" + uid, t);
                    }
                    if (GMS_PACKAGE_NAME.equals(pkg)) {
                        return null;
                    }
                }
                return chain.proceed();
            });
            deoptimize(triggerQuickFreezeActionMethod);
            log(Log.INFO, TAG, "Hooked AurogonImmobulusMode.triggerQuickFreezeAction");
        } catch (NoSuchMethodException ignored) {
            log(Log.INFO, TAG, "AurogonImmobulusMode.triggerQuickFreezeAction absent; skipped");
        }

        try {
            var removeAllowListMethod = immobulusClass.getDeclaredMethod("removeAurogonAllowList", String.class);
            hookE(removeAllowListMethod).intercept(chain -> {
                if (GMS_PACKAGE_NAME.equals(chain.getArg(0))) {
                    return null;
                }
                return chain.proceed();
            });
            deoptimize(removeAllowListMethod);
            log(Log.INFO, TAG, "Hooked AurogonImmobulusMode.removeAurogonAllowList");
        } catch (NoSuchMethodException ignored) {
            log(Log.INFO, TAG, "AurogonImmobulusMode.removeAurogonAllowList absent; skipped");
        }
    }

    private void hookDomesticPolicyManager(ClassLoader classLoader) throws ClassNotFoundException, NoSuchMethodException {
        var domesticClass = classLoader.loadClass("com.miui.server.greeze.DomesticPolicyManager");
        var deferBroadcastMethod = domesticClass.getDeclaredMethod("deferBroadcast", String.class);
        hookE(deferBroadcastMethod).intercept(chain -> {
            if (chain.getArg(0) instanceof String action
                    && (CN_DEFER_BROADCAST.contains(action) || ACTION_REMOTE_INTENT.equals(action))) {
                return false;
            }
            return chain.proceed();
        });
        deoptimize(deferBroadcastMethod);
        log(Log.INFO, TAG, "Hooked DomesticPolicyManager.deferBroadcast (FCM only)");
    }

    private void hookInternationalPolicyManager(ClassLoader classLoader) throws ClassNotFoundException, NoSuchMethodException {
        var intlClass = classLoader.loadClass("com.miui.server.greeze.InternationalPolicyManager");
        var systemServerCl = intlClass.getClassLoader();
        var isPushAppMethod = intlClass.getDeclaredMethod("isPushApp", String.class);
        hookE(isPushAppMethod).intercept(chain -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                var walker = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
                var match = walker.walk(frames -> frames.anyMatch(frame ->
                        frame.getDeclaringClass() != null
                                && frame.getDeclaringClass().getClassLoader() == systemServerCl
                                && "isRestrictNet".equals(frame.getMethodName())));
                if (match) return false;
            }
            return chain.proceed();
        });
        deoptimize(isPushAppMethod);
        log(Log.INFO, TAG, "Hooked InternationalPolicyManager.isPushApp");
    }

    @SuppressWarnings("unchecked")
    private void removeGmsFromBlackList(Field field, Object instance) {
        if (field == null) return;
        try {
            var target = Modifier.isStatic(field.getModifiers()) ? null : instance;
            if (field.get(target) instanceof List<?> rawList) {
                rawList.remove(GMS_PACKAGE_NAME);
            }
        } catch (Throwable t) {
            log(Log.WARN, TAG, "ListAppsManager blacklist mutation failed (" + field.getName() + ")", t);
        }
    }

    @SuppressWarnings("unchecked")
    private void addGmsToWhiteList(Field field, Object instance) {
        if (field == null) return;
        try {
            var target = Modifier.isStatic(field.getModifiers()) ? null : instance;
            if (field.get(target) instanceof Set<?> rawSet) {
                ((Set<String>) rawSet).add(GMS_PACKAGE_NAME);
            }
        } catch (Throwable t) {
            log(Log.WARN, TAG, "ListAppsManager whitelist mutation failed (" + field.getName() + ")", t);
        }
    }

    private void hookListAppsManager(ClassLoader classLoader) throws ClassNotFoundException {
        var listsClass = classLoader.loadClass("com.miui.server.greeze.power.ListAppsManager");
        var blackField = findDeclaredField(listsClass, "SYSTEM_BLACK_LIST", "mSystemBlackList");
        if (blackField != null) {
            // Mutate immediately when static so hot reload takes effect without waiting for constructor.
            if (Modifier.isStatic(blackField.getModifiers())) {
                removeGmsFromBlackList(blackField, null);
            }
            for (var constructor : listsClass.getDeclaredConstructors()) {
                hookE(constructor).intercept(chain -> {
                    try {
                        return chain.proceed();
                    } finally {
                        removeGmsFromBlackList(blackField, chain.getThisObject());
                    }
                });
                deoptimize(constructor);
            }
            log(Log.INFO, TAG, "Hooked ListAppsManager blacklist: " + blackField.getName());
        } else {
            log(Log.INFO, TAG, "ListAppsManager blacklist field absent; skipped");
        }

        var whiteField = findDeclaredField(listsClass, "USE_DATA_WHITE_LIST", "mUseDataWhiteList");
        if (whiteField != null) {
            if (Modifier.isStatic(whiteField.getModifiers())) {
                addGmsToWhiteList(whiteField, null);
            }
            try {
                var isInWhiteListMethod = listsClass.getDeclaredMethod("isInWhiteList", String.class);
                hookE(isInWhiteListMethod).intercept(chain -> {
                    addGmsToWhiteList(whiteField, chain.getThisObject());
                    return chain.proceed();
                });
                deoptimize(isInWhiteListMethod);
                log(Log.INFO, TAG, "Hooked ListAppsManager whitelist: " + whiteField.getName());
            } catch (NoSuchMethodException ignored) {
                log(Log.INFO, TAG, "ListAppsManager.isInWhiteList absent; skipped");
            }
        } else {
            log(Log.INFO, TAG, "ListAppsManager whitelist field absent; skipped");
        }
    }

    private void hookBroadcastQueueModernStubImpl(ClassLoader classLoader)
            throws ClassNotFoundException, NoSuchMethodException {
        var stubClass = classLoader.loadClass("com.android.server.am.BroadcastQueueModernStubImpl");
        var queueClass = classLoader.loadClass("com.android.server.am.BroadcastQueue");
        var recordClass = classLoader.loadClass("com.android.server.am.BroadcastRecord");
        var callerPackageField = findDeclaredField(recordClass, "callerPackage");
        var intentField = findDeclaredField(recordClass, "intent");
        if (callerPackageField == null || intentField == null) {
            log(Log.INFO, TAG, "BroadcastRecord fields absent; skipping checkApplicationAutoStart hook");
            return;
        }
        var checkMethod = stubClass.getDeclaredMethod("checkApplicationAutoStart", queueClass, recordClass, ResolveInfo.class);
        hookE(checkMethod).intercept(chain -> {
            try {
                var broadcastRecord = chain.getArg(1);
                if (callerPackageField.get(broadcastRecord) instanceof String callerPackage
                        && GMS_PACKAGE_NAME.equals(callerPackage)
                        && intentField.get(broadcastRecord) instanceof Intent intent
                        && ACTION_REMOTE_INTENT.equals(intent.getAction())) {
                    return true;
                }
            } catch (Throwable t) {
                log(Log.WARN, TAG, "BroadcastQueueModernStubImpl#checkApplicationAutoStart failed", t);
            }
            return chain.proceed();
        });
        deoptimize(checkMethod);
        log(Log.INFO, TAG, "Hooked BroadcastQueueModernStubImpl.checkApplicationAutoStart");
    }

    private void hookProcessPolicy(ClassLoader classLoader) throws ClassNotFoundException, NoSuchMethodException {
        var policyClass = classLoader.loadClass("com.android.server.am.ProcessPolicy");
        var getWhiteListMethod = policyClass.getDeclaredMethod("getWhiteList", int.class);
        hookE(getWhiteListMethod).intercept(chain -> {
            var result = chain.proceed();
            if (chain.getArg(0) instanceof Integer flags && (flags & 1) != 0 && result instanceof List<?> rawList) {
                var adjusted = new ArrayList<String>(rawList.size() + 2);
                for (Object item : rawList) {
                    if (item instanceof String entry) adjusted.add(entry);
                }
                if (!adjusted.contains(GMS_PACKAGE_NAME)) adjusted.add(GMS_PACKAGE_NAME);
                if (!adjusted.contains(GMS_PERSISTENT_PROCESS_NAME)) adjusted.add(GMS_PERSISTENT_PROCESS_NAME);
                return adjusted;
            }
            return result;
        });
        log(Log.INFO, TAG, "Hooked ProcessPolicy.getWhiteList");
    }

    private boolean isFcmApp(PackageManager pm, ApplicationInfo info) {
        if (info == null || info.packageName == null || isSystemApp(info)) {
            return false;
        }
        var intent = new Intent(ACTION_REMOTE_INTENT);
        intent.setPackage(info.packageName);
        return !pm.queryBroadcastReceivers(intent, 0).isEmpty();
    }

    private void hookProcessManagerService(ClassLoader classLoader) throws ClassNotFoundException {
        var pmsClass = classLoader.loadClass("com.android.server.am.ProcessManagerService");
        var recordClass = classLoader.loadClass("com.android.server.am.ProcessRecord");
        var infoField = findDeclaredField(recordClass, "info");
        var pkmsField = findDeclaredField(pmsClass, "mPkms");
        Method getAppInfoMethod = null;
        try {
            getAppInfoMethod = recordClass.getDeclaredMethod("getApplicationInfo");
            getAppInfoMethod.setAccessible(true);
        } catch (NoSuchMethodException ignored) {
        }
        final var finalGetAppInfo = getAppInfoMethod;

        if (pkmsField == null || (infoField == null && finalGetAppInfo == null)) {
            log(Log.INFO, TAG, "ProcessManagerService fields absent; skipping isForceStopEnable hook");
            return;
        }

        try {
            var isForceStopEnableMethod = pmsClass.getDeclaredMethod("isForceStopEnable", recordClass, int.class);
            hookE(isForceStopEnableMethod).intercept(chain -> {
                if (chain.getArg(1) instanceof Integer policy
                        && policy != FORCE_STOP_POLICY_USER_DEFINED
                        && pkmsField.get(chain.getThisObject()) instanceof PackageManager pm) {
                    try {
                        var procRecord = chain.getArg(0);
                        ApplicationInfo info = null;
                        if (infoField != null && infoField.get(procRecord) instanceof ApplicationInfo fInfo) {
                            info = fInfo;
                        } else if (finalGetAppInfo != null && getInvoker(finalGetAppInfo).invoke(procRecord) instanceof ApplicationInfo mInfo) {
                            info = mInfo;
                        }
                        if (isFcmApp(pm, info)) {
                            return false;
                        }
                    } catch (Throwable t) {
                        log(Log.WARN, TAG, "ProcessManagerService.isForceStopEnable check failed", t);
                    }
                }
                return chain.proceed();
            });
            deoptimize(isForceStopEnableMethod);
            log(Log.INFO, TAG, "Hooked ProcessManagerService.isForceStopEnable");
        } catch (NoSuchMethodException ignored) {
            // Fallback for older HyperOS revisions that only route via ProcessCleanerBase.
            try {
                var cleanerBaseClass = classLoader.loadClass("com.android.server.am.ProcessCleanerBase");
                var cleanerMethod = cleanerBaseClass.getDeclaredMethod(
                        "isForceStopEnable", recordClass, int.class, pmsClass);
                hookE(cleanerMethod).intercept(chain -> {
                    if (chain.getArg(1) instanceof Integer policy
                            && policy != FORCE_STOP_POLICY_USER_DEFINED
                            && pkmsField.get(chain.getArg(2)) instanceof PackageManager pm) {
                        try {
                            var procRecord = chain.getArg(0);
                            ApplicationInfo info = null;
                            if (infoField != null && infoField.get(procRecord) instanceof ApplicationInfo fInfo) {
                                info = fInfo;
                            } else if (finalGetAppInfo != null && getInvoker(finalGetAppInfo).invoke(procRecord) instanceof ApplicationInfo mInfo) {
                                info = mInfo;
                            }
                            if (isFcmApp(pm, info)) {
                                return false;
                            }
                        } catch (Throwable t) {
                            log(Log.WARN, TAG, "ProcessCleanerBase.isForceStopEnable check failed", t);
                        }
                    }
                    return chain.proceed();
                });
                deoptimize(cleanerMethod);
                log(Log.INFO, TAG, "Hooked ProcessCleanerBase.isForceStopEnable (fallback)");
            } catch (ClassNotFoundException | NoSuchMethodException fallbackIgnored) {
                log(Log.INFO, TAG, "isForceStopEnable absent on this ROM; skipped");
            }
        }
    }

    private void hookAwareResourceControl(ClassLoader classLoader) throws ClassNotFoundException {
        var arcClass = classLoader.loadClass("com.miui.server.greeze.power.AwareResourceControl");
        var blackUidsField = findDeclaredField(arcClass, "mNoNetworkBlackUids");
        if (blackUidsField == null) {
            log(Log.INFO, TAG, "AwareResourceControl.mNoNetworkBlackUids absent; skipped");
            return;
        }
        for (var constructor : arcClass.getDeclaredConstructors()) {
            hookE(constructor).intercept(chain -> {
                try {
                    return chain.proceed();
                } finally {
                    removeGmsFromBlackList(blackUidsField, chain.getThisObject());
                }
            });
            deoptimize(constructor);
        }
        log(Log.INFO, TAG, "Hooked AwareResourceControl constructors");
    }

    private void hookGmsObserver(ClassLoader classLoader) {
        try {
            var netdExecutorClass = classLoader.loadClass("com.miui.powerkeeper.utils.NetdExecutor");
            try {
                var initGmsChainMethod = netdExecutorClass.getDeclaredMethod("initGmsChain", String.class, int.class, String.class);
                hookE(initGmsChainMethod).intercept(chain -> {
                    var args = chain.getArgs().toArray();
                    args[2] = "ACCEPT";
                    return chain.proceed(args);
                });
                deoptimize(initGmsChainMethod);
                log(Log.INFO, TAG, "Hooked legacy NetdExecutor.initGmsChain");
            } catch (NoSuchMethodException ignored) {
                log(Log.INFO, TAG, "NetdExecutor.initGmsChain absent; skipping legacy hook");
            }
        } catch (ClassNotFoundException ignored) {
            log(Log.INFO, TAG, "NetdExecutor absent; skipping legacy hook");
        }

        Class<?> gmsObserverClass;
        try {
            gmsObserverClass = classLoader.loadClass("com.miui.powerkeeper.utils.GmsObserver");
        } catch (ClassNotFoundException ignored) {
            log(Log.INFO, TAG, "GmsObserver absent; skipped");
            return;
        }

        Hooker forceFalse = chain -> {
            var args = chain.getArgs().toArray();
            args[0] = false;
            return chain.proceed(args);
        };
        for (String methodName : new String[]{
                "updateGmsAlarm",
                "updateGmsNetWork",
                "updateGoogleReletivesWakelock",
                "updateFrameworkGmsNetStatus"
        }) {
            try {
                var method = gmsObserverClass.getDeclaredMethod(methodName, boolean.class);
                hookE(method).intercept(forceFalse);
                deoptimize(method);
                log(Log.INFO, TAG, "Hooked GmsObserver." + methodName);
            } catch (NoSuchMethodException ignored) {
                log(Log.INFO, TAG, "GmsObserver." + methodName + " absent; skipped");
            }
        }
    }

    private void hookGlobalFeatureConfigureHelper(ClassLoader classLoader)
            throws ClassNotFoundException, NoSuchMethodException {
        var helperClass = classLoader.loadClass("com.miui.powerkeeper.provider.GlobalFeatureConfigureHelper");
        var getDozeWhiteListAppsMethod = helperClass.getDeclaredMethod("getDozeWhiteListApps", Bundle.class);
        hookE(getDozeWhiteListAppsMethod).intercept(chain -> {
            var result = chain.proceed();
            if (result instanceof List<?> rawList) {
                var adjusted = new ArrayList<String>(rawList.size() + 1);
                for (Object item : rawList) {
                    if (item instanceof String entry) adjusted.add(entry);
                }
                if (!adjusted.contains(GMS_PACKAGE_NAME)) {
                    adjusted.add(GMS_PACKAGE_NAME);
                }
                return adjusted;
            }
            return result;
        });
        log(Log.INFO, TAG, "Hooked GlobalFeatureConfigureHelper.getDozeWhiteListApps");
    }

    private static PowerExemptionManager powerExemptionManager = null;

    @RequiresApi(Build.VERSION_CODES.S)
    private static PowerExemptionManager getPowerExemptionManager(Context context) {
        if (powerExemptionManager == null) {
            powerExemptionManager = new PowerExemptionManager(context);
        }
        return powerExemptionManager;
    }

    private void hookActivityManagerService(ClassLoader classLoader)
            throws ClassNotFoundException, NoSuchMethodException, NoSuchFieldException {
        var amsClass = classLoader.loadClass("com.android.server.am.ActivityManagerService");
        var mContextField = amsClass.getDeclaredField("mContext");
        mContextField.setAccessible(true);
        var iAppThreadClass = classLoader.loadClass("android.app.IApplicationThread");
        var iIntentReceiverClass = classLoader.loadClass("android.content.IIntentReceiver");
        var processRecordClass = classLoader.loadClass("com.android.server.am.ProcessRecord");
        var infoField = processRecordClass.getDeclaredField("info");
        infoField.setAccessible(true);
        Method getRecordMethod;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getRecordMethod = amsClass.getDeclaredMethod("getRecordForAppLOSP", iAppThreadClass);
        } else {
            getRecordMethod = amsClass.getDeclaredMethod("getRecordForAppLocked", iAppThreadClass);
        }
        Method broadcastMethod;
        int intentArgIndex;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intentArgIndex = 2;
            broadcastMethod = amsClass.getDeclaredMethod("broadcastIntentWithFeature",
                    iAppThreadClass, String.class,
                    Intent.class, String.class, iIntentReceiverClass,
                    int.class, String.class, Bundle.class,
                    String[].class, String[].class,
                    String[].class, int.class, Bundle.class,
                    boolean.class, boolean.class, int.class);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            intentArgIndex = 2;
            broadcastMethod = amsClass.getDeclaredMethod("broadcastIntentWithFeature",
                    iAppThreadClass, String.class,
                    Intent.class, String.class, iIntentReceiverClass,
                    int.class, String.class, Bundle.class,
                    String[].class, String[].class, int.class, Bundle.class,
                    boolean.class, boolean.class, int.class);
        } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.R) {
            intentArgIndex = 2;
            broadcastMethod = amsClass.getDeclaredMethod("broadcastIntentWithFeature",
                    iAppThreadClass, String.class,
                    Intent.class, String.class, iIntentReceiverClass,
                    int.class, String.class, Bundle.class,
                    String[].class, int.class, Bundle.class,
                    boolean.class, boolean.class, int.class);
        } else {
            intentArgIndex = 1;
            broadcastMethod = amsClass.getDeclaredMethod("broadcastIntent",
                    iAppThreadClass,
                    Intent.class, String.class, iIntentReceiverClass,
                    int.class, String.class, Bundle.class,
                    String[].class, int.class, Bundle.class,
                    boolean.class, boolean.class, int.class);
        }
        hookE(broadcastMethod).intercept(chain -> {
            if (chain.getArg(intentArgIndex) instanceof Intent intent
                    && ACTION_REMOTE_INTENT.equals(intent.getAction())
                    && getInvoker(getRecordMethod).invoke(chain.getThisObject(), chain.getArg(0)) instanceof Object app
                    && infoField.get(app) instanceof ApplicationInfo info
                    && GMS_PACKAGE_NAME.equals(info.packageName)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                        && intent.getPackage() instanceof String packageName
                        && mContextField.get(chain.getThisObject()) instanceof Context mContext) {
                    getPowerExemptionManager(mContext).addToTemporaryAllowList(
                            packageName, 102 /* PowerExemptionManager.REASON_PUSH_MESSAGING_OVER_QUOTA */,
                            "GOOGLE_C2DM", FCM_TEMP_ALLOWLIST_DURATION_MS);
                }
                if ((intent.getFlags() & Intent.FLAG_INCLUDE_STOPPED_PACKAGES) == 0) {
                    intent.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
                }
            }
            return chain.proceed();
        });
        deoptimize(broadcastMethod);
        log(Log.INFO, TAG, "Hooked ActivityManagerService." + broadcastMethod.getName());
    }
}

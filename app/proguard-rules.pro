# ==============================================================================
# GalaxyCameraTools R8 Full Mode 最適化ルール
# ==============================================================================

# 積極的なインライン化・アクセス最適化・内部パッケージ集約を有効化
-optimizationpasses 5
-allowaccessmodification
-repackageclasses 'o'

# Vector (libxposed API 102) のエントリーポイントとライフサイクルメソッドを保持
-keep class net.ryuya_dev.galaxycamera.HookEntry {
    public <init>();
    public void onModuleLoaded(io.github.libxposed.api.XposedModuleInterface$ModuleLoadedParam);
    public void onPackageReady(io.github.libxposed.api.XposedModuleInterface$PackageReadyParam);
    public boolean onHotReloading(io.github.libxposed.api.XposedModuleInterface$HotReloadingParam);
    public void onHotReloaded(io.github.libxposed.api.XposedModuleInterface$HotReloadedParam);
}

# AndroidManifest 登録コンポーネント
-keep class net.ryuya_dev.galaxycamera.ModuleApplication { public <init>(); }
-keep class net.ryuya_dev.galaxycamera.ConfigurationAccessReceiver { public <init>(); }
-keep class net.ryuya_dev.galaxycamera.ConfigProvider { public <init>(); }
-keep class net.ryuya_dev.galaxycamera.compat.DexKitProvider { public <init>(); }

# libxposed service の Binder / AIDL / Parcelable 境界のみ保持
-keep class io.github.libxposed.service.XposedProvider { public <init>(); }
-keep class io.github.libxposed.service.XposedServiceHelper {
    static void onBinderReceived(android.os.IBinder);
}
-keep interface io.github.libxposed.service.I* { *; }
-keep class io.github.libxposed.service.I*$Stub* { *; }
-keep class io.github.libxposed.service.* implements android.os.Parcelable {
    public static final ** CREATOR;
}

# DexKit JNI (libdexkit.so) から直接参照される native メソッドのみ保持
-keepclasseswithmembers,includedescriptorclasses class org.luckypray.dexkit.** {
    native <methods>;
}

# ホストアプリ側 ClassLoader / DexKit へ文字列で渡すライブラリクラス名の R8 書き換えを防止
-keep class androidx.lifecycle.LifecycleOwner

# compileOnly 依存に対する警告抑止
-dontwarn io.github.libxposed.**
-dontwarn org.luckypray.dexkit.**

package io.wallpaperengine.wrapper;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Point;
import android.graphics.PointF;

import java.util.Locale;

import io.wallpaperengine.weutil.VirtualFileRange;
import io.wallpaperengine.weutil.WallpaperInfoSparse;

/** JNI API required for the optional, separately installed scene module. */
public final class SceneLib {

    private static boolean isInitialized;
    public static AssetManager sharedAssetManager;

    private native void init(String internalStoragePath, String assetTime, AssetManager assetManager);

    public native void applySceneProperties(int context, String jsonProperties);
    public native void cancelLoadingScene(int context);
    public native void destroyContext(int context);
    public native WallpaperInfoSparse[] enumerateWallpapers();
    public native String getLocalization(String token);
    public native boolean getSceneCanvasSize(int context, PointF size);
    public native int getSceneFeatureFlags(int context);
    public native String getSceneProperties(int context);
    public native String getUserLocalizations(String filePath);
    public native VirtualFileRange getWallpaperFileVirtualOffset(String filePath);
    public native byte[] getWallpaperInfoPreviewBitmap(String filePath);
    public native WallpaperInfoSparse getWallpaperInfoSparse(String filePath);
    public native String getWallpaperProjectString(String filePath, String key);
    public native Point getWallpaperResolution(String filePath);
    public native String getWallpaperType(String filePath);
    public native int initContext(Context androidContext);
    public native void initScene(int context, String file, int shadowQuality);
    public native boolean isWallpaperVersionValid(String filePath);
    public native void resizeScene(int context, int width, int height);
    public native void sendAudioData(int context, float[] fft64);
    public native void sendForceInput(int context, float x, float y);
    public native void sendFreeAlignmentXForm(int context, float[] xForm);
    public native void sendGravityInput(int context, float gravityX, float gravityY, float gravityZ);
    public native void sendNormalizedParallaxOffset(int context, boolean enabled, float x, float y, float maxDistance, float speedFactor);
    public native void sendTouchInput(int context, boolean down, float x, float y);
    public native void setLanguage(String tag);
    public native void setLogToFileEnabled(boolean enabled);
    public native void shutdownScene(int context);
    public native void updateScene(int context);

    public void initialize(Context context, AssetManager assets) {
        synchronized (SceneLib.class) {
            if (isInitialized) return;
            sharedAssetManager = assets;
            init(context.getFilesDir().getAbsolutePath(), "1796928507", assets);
            setLanguage(Locale.getDefault().toLanguageTag());
            isInitialized = true;
        }
    }
}

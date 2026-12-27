package diary.local;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.view.TextureView;
import android.view.View;
import java.io.IOException;
import java.io.OutputStream;

@SuppressWarnings("deprecation")
final class FrontPreview implements TextureView.SurfaceTextureListener {
    private final TextureView view;
    private final Runnable failure, firstFrame;
    private Camera camera;
    private boolean active, ready;
    private int width, height;

    FrontPreview(TextureView view, Runnable failure, Runnable firstFrame) {
        this.view = view;
        this.failure = failure;
        this.firstFrame = firstFrame;
        view.setSurfaceTextureListener(this);
    }

    void start() {
        active = true;
        view.setVisibility(View.VISIBLE);
        if (view.isAvailable()) open(view.getSurfaceTexture());
    }

    private void open(SurfaceTexture surface) {
        if (!active || camera != null) return;
        try {
            Camera.CameraInfo info = new Camera.CameraInfo();
            for (int i = 0; i < Camera.getNumberOfCameras(); i++) {
                Camera.getCameraInfo(i, info);
                if (info.facing != Camera.CameraInfo.CAMERA_FACING_FRONT) continue;
                camera = Camera.open(i);
                camera.setErrorCallback((error, source) -> {
                    if (camera == source) failure.run();
                });
                int rotation = view.getDisplay().getRotation() * 90;
                int angle = (360 - (info.orientation + rotation) % 360) % 360;
                camera.setDisplayOrientation(angle);
                Camera.Size size = camera.getParameters().getPreviewSize();
                width = angle % 180 == 0 ? size.width : size.height;
                height = angle % 180 == 0 ? size.height : size.width;
                view.setScaleX((float)width / height);
                camera.setPreviewTexture(surface);
                camera.startPreview();
                return;
            }
        } catch (IOException | RuntimeException unavailable) {
            // No fallback to a rear camera.
        }
        failure.run();
    }

    Bitmap frame() {
        if (!active || !ready || !view.isShown() || !view.hasWindowFocus()) return null;
        try { return view.getBitmap(width, height); }
        catch (RuntimeException unavailable) { return null; }
    }

    void stop() {
        active = ready = false;
        Camera previous = camera;
        camera = null;
        if (previous != null) previous.release();
        view.setVisibility(View.GONE);
    }

    public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) { open(s); }
    public void onSurfaceTextureUpdated(SurfaceTexture s) {
        if (!active || ready || camera == null || !view.isShown() || !view.hasWindowFocus()) return;
        ready = true;
        firstFrame.run();
    }
    public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) {}
    public boolean onSurfaceTextureDestroyed(SurfaceTexture s) {
        if (active) failure.run();
        return true;
    }

    static boolean save(ContentResolver resolver, Bitmap image) {
        boolean modern = Build.VERSION.SDK_INT >= 29;
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, "Diary-" + System.currentTimeMillis() + ".jpg");
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        if (modern) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/DeepMindDiary");
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
        }
        Uri uri = null;
        try {
            uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) return false;
            try (OutputStream out = resolver.openOutputStream(uri)) {
                if (out == null || !image.compress(Bitmap.CompressFormat.JPEG, 92, out))
                    throw new IOException();
            }
            if (modern) {
                values.clear();
                values.put(MediaStore.Images.Media.IS_PENDING, 0);
                if (resolver.update(uri, values, null, null) != 1) throw new IOException();
            }
            return true;
        } catch (IOException | RuntimeException failed) {
            if (uri != null) {
                try { resolver.delete(uri, null, null); } catch (RuntimeException ignored) {}
            }
            return false;
        } finally {
            image.recycle();
        }
    }
}

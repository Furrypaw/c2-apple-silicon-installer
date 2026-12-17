import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import org.lwjgl.opengl.EXTFramebufferObject;
import org.lwjgl.opengl.GL11;

/**
 * Retina support for Cultris II.
 *
 * The native bridge (resources/libs-arm64/libC2HiDpi.jnilib) switches the
 * game window's OpenGL surface to full Retina resolution. The game still sizes
 * its viewport in window points, so its glViewport / glBindFramebuffer calls
 * are redirected here: the logical viewport is remembered and multiplied by
 * the real pixels-per-point ratio whenever the window (framebuffer 0) is the
 * render target. Offscreen framebuffers keep the game's own sizes.
 *
 * In fullscreen the native side reports the ratio between LWJGL's pinned
 * drawable and the game's display mode, so the same scaling applies.
 *
 * Toggled by settings/display-hidpi.txt (C2 Settings -> Display -> Retina
 * resolution, off by default); -Dc2.hidpi=true/false overrides the file.
 */
public final class C2HiDpi {
    private static int viewX;
    private static int viewY;
    private static int viewW;
    private static int viewH;
    private static boolean offscreen;

    private static boolean initDone;
    private static volatile boolean nativeAvailable;
    private static boolean hidpi;
    private static float loggedScale = -1.0f;

    private C2HiDpi() {
    }

    private static native float nativeEnable();

    private static native float nativeScale(boolean hidpi);

    private static native void nativeLockAspect(float heightOverWidth);

    private static native float nativeMouseScaleX();

    private static native float nativeMouseScaleY();

    /** Called from the patched MacOSXNativeMouse.mouseMoved (AppKit thread). */
    public static float mouseX(float x) {
        if (!nativeAvailable) {
            return x;
        }
        try {
            return x * nativeMouseScaleX();
        } catch (Throwable t) {
            return x;
        }
    }

    public static float mouseY(float y) {
        if (!nativeAvailable) {
            return y;
        }
        try {
            return y * nativeMouseScaleY();
        } catch (Throwable t) {
            return y;
        }
    }

    public static void viewport(int x, int y, int w, int h) {
        viewX = x;
        viewY = y;
        viewW = w;
        viewH = h;
        apply();
    }

    public static void bindFramebuffer(int target, int framebuffer) {
        org.lwjgl.opengl.yb_962.method5779(target, framebuffer);
        framebufferChanged(target, framebuffer);
    }

    public static void bindFramebufferEXT(int target, int framebuffer) {
        EXTFramebufferObject.method3441(target, framebuffer);
        framebufferChanged(target, framebuffer);
    }

    private static void framebufferChanged(int target, int framebuffer) {
        // GL_FRAMEBUFFER (0x8D40) or GL_DRAW_FRAMEBUFFER (0x8CA9) decide where pixels go.
        if (target == 0x8D40 || target == 0x8CA9) {
            boolean nowOffscreen = framebuffer != 0;
            if (nowOffscreen != offscreen) {
                offscreen = nowOffscreen;
                apply();
            }
        }
    }

    private static void apply() {
        float s = offscreen ? 1.0f : scaleFactor();
        if (s == 1.0f) {
            GL11.method3865(viewX, viewY, viewW, viewH);
        } else {
            GL11.method3865(Math.round(viewX * s), Math.round(viewY * s),
                    Math.round(viewW * s), Math.round(viewH * s));
        }
    }

    private static void init() {
        initDone = true;
        hidpi = enabledBySettings();
        try {
            File lib = new File("resources/libs-arm64/libC2HiDpi.jnilib");
            if (!lib.isFile()) {
                System.out.println("[C2 patch] Display helper unavailable: missing " + lib.getPath());
                return;
            }
            System.load(lib.getAbsolutePath());
            // The helper is also needed with Retina off: it fixes fullscreen mouse positions.
            float s = hidpi ? nativeEnable() : 1.0f;
            nativeAvailable = s > 0.0f;
            System.out.println("[C2 patch] Retina rendering " + (!hidpi ? "disabled in settings"
                    : nativeAvailable ? "enabled" : "unavailable (no OpenGL view)"));
        } catch (Throwable t) {
            System.out.println("[C2 patch] Display helper unavailable: " + t);
        }
    }

    private static boolean enabledBySettings() {
        String value = System.getProperty("c2.hidpi");
        if (value == null) {
            File file = new File("settings/display-hidpi.txt");
            if (file.isFile()) {
                try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
                    value = reader.readLine();
                } catch (Exception ignored) {
                    value = null;
                }
            }
        }
        if (value == null) {
            return false;
        }
        value = value.trim();
        return "1".equals(value) || "true".equalsIgnoreCase(value) || "yes".equalsIgnoreCase(value);
    }

    public static float scaleFactor() {
        if (!initDone) {
            init();
        }
        if (!nativeAvailable) {
            return 1.0f;
        }
        float s;
        try {
            s = nativeScale(hidpi);
            if (C2WindowResize.enabled()) {
                // Keep the resizable window at the game's aspect (FE_76.field826 = height / width).
                nativeLockAspect(FE_76.field826);
            }
        } catch (Throwable t) {
            s = 1.0f;
        }
        if (s <= 0.0f) {
            s = 1.0f;
        }
        if (s != loggedScale) {
            loggedScale = s;
            System.out.println("[C2 patch] Retina pixel scale factor: " + s);
        }
        return s;
    }
}

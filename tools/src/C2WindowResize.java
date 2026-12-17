import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;

/**
 * Decides whether the game window may be resized with the mouse.
 *
 * Off by default (experimental). Enabled by settings/disable-window-resize.txt
 * containing 0 (C2 Settings -> Display -> Resizable window). The system
 * property -Dc2.disableWindowResize=true/false overrides the file.
 *
 * A resizable window always uses the game's 16:9 layout (FE_76.field826 =
 * height / width, FE_76.field822 = 16 * field826) and is locked to 16:9.
 */
public final class C2WindowResize {
    private static final float ASPECT_16_9 = 0.5625f; // height / width
    private static Boolean enabled;

    private C2WindowResize() {
    }

    /** Filters LWJGL's "resizable" flag when the window is created. */
    public static boolean allow(boolean requested) {
        // libC2HiDpi makes live resizing safe (see c2_hidpi.m); without it, keep the window fixed.
        boolean helper = new File("resources/libs-arm64/libC2HiDpi.jnilib").isFile();
        boolean result = requested && enabled() && helper;
        System.out.println("[C2 patch] Window resizing " + (result ? "enabled (experimental)" : "disabled"));
        return result;
    }

    /**
     * Resizable windows always use the 16:9 layout (the game otherwise picks
     * 16:10 on 16:10 desktops), and the window is locked to that shape.
     * Called before the window is created; fullscreen keeps the game's choice.
     */
    public static void useWidescreenLayout(boolean fullscreen) {
        if (!fullscreen && enabled()) {
            FE_76.field826 = ASPECT_16_9;
            FE_76.field822 = 16.0f * ASPECT_16_9;
        }
    }

    public static synchronized boolean enabled() {
        if (enabled == null) {
            String disable = System.getProperty("c2.disableWindowResize");
            if (disable == null) {
                disable = readFirstLine("settings/disable-window-resize.txt");
            }
            boolean off = disable == null
                    || !("0".equals(disable.trim()) || "false".equalsIgnoreCase(disable.trim()) || "no".equalsIgnoreCase(disable.trim()));
            enabled = Boolean.valueOf(!off);
        }
        return enabled.booleanValue();
    }

    private static String readFirstLine(String path) {
        File file = new File(path);
        if (!file.isFile()) {
            return null;
        }
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            return reader.readLine();
        } catch (Exception ignored) {
            return null;
        }
    }
}

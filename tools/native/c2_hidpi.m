// Retina backbuffer support for Cultris II (LWJGL 2 on macOS).
//
// LWJGL 2.9.3's own enableHighDPI request does not take effect on current
// macOS: the window reports a 2x backing scale, but the OpenGL drawable stays
// at 1x. This bridge turns on wantsBestResolutionOpenGLSurface on the view
// behind the current OpenGL context and refreshes the context, then reports
// the real drawable-pixels-per-point ratio so Java can scale the viewport.
//
// Fullscreen: LWJGL 2 does not change the display mode on macOS. It pins the
// drawable to the display-mode size with kCGLCPSurfaceBackingSize and lets
// the compositor stretch it over the screen. The game draws in display-mode
// units, so the drawable has exactly the size the game expects (scale 1). If
// that mode is smaller than the screen's real pixel count, the pinned size is
// multiplied by an integer factor so fullscreen also renders at Retina
// resolution, and that factor is reported as the scale.
//
// Mouse: LWJGL reports mouse positions in window points, which only matches
// the game's coordinates in windowed mode. In fullscreen the game uses
// display-mode units, so the ratio (display mode / window points) is kept for
// Java to scale incoming mouse positions.
//
// Resize safety: LWJGL's view observes NSViewGlobalFrameDidChangeNotification
// (-_surfaceNeedsUpdate:) and calls -[NSOpenGLContext update] right away on
// the main thread, while the game thread may be drawing with the same
// context. During a live window resize that swaps the drawable mid-frame and
// crashes inside AppleMetalOpenGLRenderer. LWJGL already updates the context
// once per frame from the game thread (nUpdate, run synchronously on the main
// thread), so the notification handler is replaced with a no-op when this
// library loads.
//
// Build:
//   clang -dynamiclib -arch arm64 -O2 -mmacosx-version-min=11.0 -fobjc-arc \
//     -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/darwin" \
//     -framework Cocoa -framework OpenGL c2_hidpi.m -o libC2HiDpi.jnilib

#define GL_SILENCE_DEPRECATION
#pragma clang diagnostic ignored "-Wdeprecated-declarations"
#import <Cocoa/Cocoa.h>
#import <OpenGL/OpenGL.h>
#import <jni.h>
#import <objc/runtime.h>
#include <math.h>

// Fixed backing size we installed on top of LWJGL's fullscreen size, so we
// can recognise it on later calls (and notice when LWJGL replaces it).
static GLint pinnedW, pinnedH;
static float pinnedScale = 1.0f;
// Display-mode size LWJGL pinned (before our upscaling).
static GLint modeW, modeH;
// Window-points -> game-coordinates factor for mouse positions.
static volatile float mouseScaleX = 1.0f, mouseScaleY = 1.0f;

static NSSize viewPixels(NSView *view) {
    NSRect bounds = [view bounds];
    // convertRectToBacking reflects the window's screen even when the view
    // does not request a high-resolution surface.
    return [view convertRectToBacking:bounds].size;
}

// In fullscreen LWJGL's view has bounds that do not match its frame (e.g.
// bounds 378x230 for a 1512x950 frame). Its mouse handler converts positions
// with convertPoint:toView:, which multiplies them by frame / bounds, so raw
// positions span window size * frame / bounds. The window's content area is
// the reliable on-screen size.
static NSSize windowPoints(NSView *view) {
    NSWindow *window = [view window];
    if (window == nil) {
        return [view bounds].size;
    }
    return [window contentRectForFrameRect:[window frame]].size;
}

static NSSize windowPixels(NSView *view) {
    NSWindow *window = [view window];
    NSSize points = windowPoints(view);
    CGFloat factor = window == nil ? 1.0 : [window backingScaleFactor];
    return NSMakeSize(points.width * factor, points.height * factor);
}

static void updateMouseScale(NSView *view) {
    NSSize points = windowPoints(view);
    NSSize frame = [view frame].size;
    NSSize bounds = [view bounds].size;
    float sx = 1.0f, sy = 1.0f;
    if (modeW > 0 && modeH > 0 && points.width > 0 && points.height > 0
            && frame.width > 0 && frame.height > 0 && bounds.width > 0 && bounds.height > 0) {
        sx = (float) (modeW / points.width * (bounds.width / frame.width));
        sy = (float) (modeH / points.height * (bounds.height / frame.height));
    }
    mouseScaleX = sx;
    mouseScaleY = sy;
}

static void runOnMain(void (^block)(void)) {
    if ([NSThread isMainThread]) {
        block();
    } else {
        dispatch_sync(dispatch_get_main_queue(), block);
    }
}

static float backingRatio(NSView *view) {
    NSRect bounds = [view bounds];
    if (bounds.size.width <= 0) {
        return 1.0f;
    }
    return (float) (viewPixels(view).width / bounds.size.width);
}

static void ensureBestResolution(NSOpenGLContext *ctx, NSView *view) {
    if (![view respondsToSelector:@selector(setWantsBestResolutionOpenGLSurface:)]
            || [view wantsBestResolutionOpenGLSurface]) {
        return;
    }
    runOnMain(^{
        [view setWantsBestResolutionOpenGLSurface:YES];
        // AppKit requires -update on the main thread when the context has a view.
        [ctx update];
    });
}

// Fullscreen path. Returns the scale between the drawable and the game's
// display-mode size, upscaling the pinned drawable when the screen has room.
static float fullscreenScale(NSOpenGLContext *ctx, NSView *view, CGLContextObj cgl, BOOL hidpi) {
    GLint dim[2] = {0, 0};
    if (CGLGetParameter(cgl, kCGLCPSurfaceBackingSize, dim) != kCGLNoError || dim[0] <= 0 || dim[1] <= 0) {
        return 1.0f;
    }
    if (dim[0] == pinnedW && dim[1] == pinnedH && pinnedW > 0) {
        updateMouseScale(view);
        return pinnedScale;
    }
    // LWJGL (re)installed its own size: dim is the game's display mode.
    pinnedW = pinnedH = 0;
    pinnedScale = 1.0f;
    modeW = dim[0];
    modeH = dim[1];
    updateMouseScale(view);
    if (!hidpi) {
        return 1.0f;
    }
    NSSize pixels = windowPixels(view);
    double fit = fmin(pixels.width / dim[0], pixels.height / dim[1]);
    int factor = (int) floor(fit + 0.01);
    if (factor > 4) {
        factor = 4;
    }
    if (factor < 2) {
        return 1.0f;
    }
    GLint up[2] = {dim[0] * factor, dim[1] * factor};
    if (CGLSetParameter(cgl, kCGLCPSurfaceBackingSize, up) != kCGLNoError) {
        return 1.0f;
    }
    runOnMain(^{
        [ctx update];
    });
    pinnedW = up[0];
    pinnedH = up[1];
    pinnedScale = (float) factor;
    return pinnedScale;
}

// Enables the high-resolution surface. Must be called on the thread that owns
// the current OpenGL context. Returns 1 when an OpenGL view was found, 0 if not.
JNIEXPORT jfloat JNICALL Java_C2HiDpi_nativeEnable(JNIEnv *env, jclass cls) {
    NSOpenGLContext *ctx = [NSOpenGLContext currentContext];
    NSView *view = ctx == nil ? nil : [ctx view];
    if (view == nil) {
        return 0.0f;
    }
    ensureBestResolution(ctx, view);
    return 1.0f;
}

// Current ratio between the OpenGL drawable and the game's logical
// coordinates. Follows the window between Retina / non-Retina displays and
// between windowed and fullscreen; also refreshes the mouse scale. With
// hidpi false nothing is upscaled. Returns 0 if no OpenGL view was found.
JNIEXPORT jfloat JNICALL Java_C2HiDpi_nativeScale(JNIEnv *env, jclass cls, jboolean hidpi) {
    NSOpenGLContext *ctx = [NSOpenGLContext currentContext];
    NSView *view = ctx == nil ? nil : [ctx view];
    if (view == nil) {
        return 0.0f;
    }
    CGLContextObj cgl = [ctx CGLContextObj];
    GLint fixedSize = 0;
    if (cgl != NULL && CGLIsEnabled(cgl, kCGLCESurfaceBackingSize, &fixedSize) == kCGLNoError && fixedSize) {
        return fullscreenScale(ctx, view, cgl, hidpi);
    }
    pinnedW = pinnedH = 0;
    modeW = modeH = 0;
    updateMouseScale(view);
    if (hidpi) {
        // LWJGL may have recreated the view (e.g. after leaving fullscreen).
        ensureBestResolution(ctx, view);
    }
    if (![view wantsBestResolutionOpenGLSurface]) {
        return 1.0f;
    }
    return backingRatio(view);
}

// Readable from any thread (mouse events arrive on the AppKit thread).
JNIEXPORT jfloat JNICALL Java_C2HiDpi_nativeMouseScaleX(JNIEnv *env, jclass cls) {
    return mouseScaleX;
}

JNIEXPORT jfloat JNICALL Java_C2HiDpi_nativeMouseScaleY(JNIEnv *env, jclass cls) {
    return mouseScaleY;
}

static void surfaceNeedsUpdateNoop(id self, SEL _cmd, NSNotification *notification) {
    // Deliberately empty: see "Resize safety" at the top of this file.
}

__attribute__((constructor))
static void installResizeSafety(void) {
    Class view = objc_getClass("MacOSXOpenGLView");
    Method method = view == Nil ? NULL : class_getInstanceMethod(view, NSSelectorFromString(@"_surfaceNeedsUpdate:"));
    if (method != NULL) {
        method_setImplementation(method, (IMP) surfaceNeedsUpdateNoop);
    } else {
        fprintf(stderr, "[C2 patch] Resize safety unavailable: LWJGL view not found\n");
    }
}

// Window whose aspect ratio was last locked (compared by address only).
static void *lockedWindow;
static float lockedRatio;

// Keeps a resizable game window at the game's drawing aspect ratio
// (height / width), so resizing never adds letterbox bars. Snaps the current
// size once (keeping the top-left corner) and constrains later live resizes.
// Cheap when nothing changed; skipped in fullscreen and for fixed windows.
JNIEXPORT void JNICALL Java_C2HiDpi_nativeLockAspect(JNIEnv *env, jclass cls, jfloat ratio) {
    NSOpenGLContext *ctx = [NSOpenGLContext currentContext];
    NSWindow *window = ctx == nil ? nil : [[ctx view] window];
    if (window == nil || ratio <= 0.0f) {
        return;
    }
    if ((__bridge void *) window == lockedWindow && ratio == lockedRatio) {
        return;
    }
    CGLContextObj cgl = [ctx CGLContextObj];
    GLint fixedSize = 0;
    if (cgl != NULL && CGLIsEnabled(cgl, kCGLCESurfaceBackingSize, &fixedSize) == kCGLNoError && fixedSize) {
        return;
    }
    lockedWindow = (__bridge void *) window;
    lockedRatio = ratio;
    dispatch_async(dispatch_get_main_queue(), ^{
        if (([window styleMask] & NSWindowStyleMaskResizable) == 0) {
            return;
        }
        [window setContentAspectRatio:NSMakeSize(1000.0, 1000.0 * ratio)];
        NSRect frame = [window frame];
        NSRect content = [window contentRectForFrameRect:frame];
        CGFloat height = round(content.size.width * ratio);
        if (fabs(height - content.size.height) >= 1.0) {
            content.size.height = height;
            NSRect snapped = [window frameRectForContentRect:content];
            snapped.origin.y = NSMaxY(frame) - snapped.size.height;
            [window setFrame:snapped display:YES];
        }
    });
}

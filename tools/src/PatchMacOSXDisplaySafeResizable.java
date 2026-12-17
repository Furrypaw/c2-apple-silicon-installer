import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Window resizing for the remapped LWJGL 2.9.3 MacOSXDisplay.
 *
 * - createWindow (method4708): the "resizable" flag (local 7) goes through
 *   C2WindowResize.allow, so the window is created resizable only when the
 *   user enabled it. Creating the window runs on the AppKit main thread.
 * - setResizable (method4721) becomes a no-op: its native side calls
 *   -[NSWindow setStyleMask:] from the game thread, which current macOS
 *   rejects (crash). Resizability is decided once, at window creation.
 */
public class PatchMacOSXDisplaySafeResizable {
    public static void main(String[] args) throws Exception {
        Path in = Paths.get(args[0]);
        Path out = Paths.get(args[1]);
        ClassReader cr = new ClassReader(Files.readAllBytes(in));
        ClassWriter cw = new ClassWriter(cr, ClassWriter.COMPUTE_MAXS);
        final int[] counts = new int[2];
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
                if (name.equals("method4708") && desc.equals("(Lorg/lwjgl/opengl/C_724;Lorg/lwjgl/opengl/DisplayMode;Ljava/awt/Canvas;II)V")) {
                    MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                    return new MethodVisitor(Opcodes.ASM9, mv) {
                        @Override
                        public void visitVarInsn(int opcode, int var) {
                            super.visitVarInsn(opcode, var);
                            if (opcode == Opcodes.ILOAD && var == 7) {
                                super.visitMethodInsn(Opcodes.INVOKESTATIC, "C2WindowResize", "allow", "(Z)Z", false);
                                counts[0]++;
                            }
                        }
                    };
                }
                if (name.equals("method4721") && desc.equals("(Z)V")) {
                    MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                    mv.visitCode();
                    mv.visitInsn(Opcodes.RETURN);
                    mv.visitMaxs(0, 0);
                    mv.visitEnd();
                    counts[1]++;
                    return null;
                }
                return super.visitMethod(access, name, desc, signature, exceptions);
            }
        };
        cr.accept(cv, 0);
        if (counts[0] == 0 || counts[1] == 0) {
            throw new IllegalStateException("PatchMacOSXDisplaySafeResizable: expected code not found in " + in
                    + " (resizable loads=" + counts[0] + ", setResizable=" + counts[1] + ")");
        }
        System.out.println("PatchMacOSXDisplaySafeResizable: resizable loads=" + counts[0]);
        Files.createDirectories(out.getParent());
        Files.write(out, cw.toByteArray());
    }
}

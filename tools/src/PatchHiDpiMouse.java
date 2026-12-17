import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Scales absolute mouse positions in MacOSXNativeMouse.mouseMoved through
 * C2HiDpi, so fullscreen clicks land where they are drawn. LWJGL reports
 * window points, while in fullscreen the game uses display-mode units.
 * Relative deltas (grabbed mouse) are left alone.
 */
public class PatchHiDpiMouse {
    public static void main(String[] args) throws Exception {
        Path in = Paths.get(args[0]);
        Path out = Paths.get(args[1]);
        ClassReader cr = new ClassReader(Files.readAllBytes(in));
        ClassWriter cw = new ClassWriter(cr, ClassWriter.COMPUTE_MAXS);
        final boolean[] patched = new boolean[1];
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if (!name.equals("mouseMoved") || !desc.equals("(FFFFFJ)V")) {
                    return mv;
                }
                patched[0] = true;
                return new MethodVisitor(Opcodes.ASM9, mv) {
                    @Override
                    public void visitCode() {
                        super.visitCode();
                        super.visitVarInsn(Opcodes.FLOAD, 1);
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "C2HiDpi", "mouseX", "(F)F", false);
                        super.visitVarInsn(Opcodes.FSTORE, 1);
                        super.visitVarInsn(Opcodes.FLOAD, 2);
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "C2HiDpi", "mouseY", "(F)F", false);
                        super.visitVarInsn(Opcodes.FSTORE, 2);
                    }
                };
            }
        };
        cr.accept(cv, 0);
        if (!patched[0]) {
            throw new IllegalStateException("mouseMoved(FFFFFJ)V not found in " + in);
        }
        System.out.println("PatchHiDpiMouse: mouseMoved patched");
        Files.createDirectories(out.getParent());
        Files.write(out, cw.toByteArray());
    }
}

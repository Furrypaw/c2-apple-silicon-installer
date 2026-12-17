import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Redirects the renderer's (FE_76) glViewport and glBindFramebuffer calls to
 * C2HiDpi so the window viewport is scaled to the Retina backbuffer.
 * Can be applied on top of other FE_76 patches (input == output is fine).
 */
public class PatchHiDpiViewport {
    public static void main(String[] args) throws Exception {
        Path in = Paths.get(args[0]);
        Path out = Paths.get(args[1]);
        ClassReader cr = new ClassReader(Files.readAllBytes(in));
        ClassWriter cw = new ClassWriter(cr, 0);
        final int[] counts = new int[3];
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                return new MethodVisitor(Opcodes.ASM9, mv) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String mname, String mdesc, boolean itf) {
                        if (opcode == Opcodes.INVOKESTATIC) {
                            if (owner.equals("org/lwjgl/opengl/GL11") && mname.equals("method3865") && mdesc.equals("(IIII)V")) {
                                super.visitMethodInsn(opcode, "C2HiDpi", "viewport", mdesc, false);
                                counts[0]++;
                                return;
                            }
                            if (owner.equals("org/lwjgl/opengl/yb_962") && mname.equals("method5779") && mdesc.equals("(II)V")) {
                                super.visitMethodInsn(opcode, "C2HiDpi", "bindFramebuffer", mdesc, false);
                                counts[1]++;
                                return;
                            }
                            if (owner.equals("org/lwjgl/opengl/EXTFramebufferObject") && mname.equals("method3441") && mdesc.equals("(II)V")) {
                                super.visitMethodInsn(opcode, "C2HiDpi", "bindFramebufferEXT", mdesc, false);
                                counts[2]++;
                                return;
                            }
                        }
                        super.visitMethodInsn(opcode, owner, mname, mdesc, itf);
                    }
                };
            }
        };
        cr.accept(cv, 0);
        if (counts[0] == 0) {
            throw new IllegalStateException("No glViewport calls found in " + in);
        }
        System.out.println("PatchHiDpiViewport: viewport=" + counts[0]
                + " bindFramebuffer=" + counts[1] + " bindFramebufferEXT=" + counts[2]);
        Files.createDirectories(out.getParent());
        Files.write(out, cw.toByteArray());
    }
}

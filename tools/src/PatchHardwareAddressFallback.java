import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Redirects NetworkInterface.getHardwareAddress() calls in the network client
 * class (bc_379) to C2MacFallback.hardwareAddress(), so the game can connect
 * through a VPN tunnel interface that has no MAC address.
 */
public class PatchHardwareAddressFallback {
    public static void main(String[] args) throws Exception {
        Path in = Paths.get(args[0]);
        Path out = Paths.get(args[1]);
        ClassReader cr = new ClassReader(Files.readAllBytes(in));
        ClassWriter cw = new ClassWriter(cr, 0);
        final int[] replaced = {0};
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                return new MethodVisitor(Opcodes.ASM9, mv) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String mname, String mdesc, boolean itf) {
                        if (opcode == Opcodes.INVOKEVIRTUAL
                                && owner.equals("java/net/NetworkInterface")
                                && mname.equals("getHardwareAddress")
                                && mdesc.equals("()[B")) {
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, "C2MacFallback", "hardwareAddress",
                                    "(Ljava/net/NetworkInterface;)[B", false);
                            replaced[0]++;
                            return;
                        }
                        super.visitMethodInsn(opcode, owner, mname, mdesc, itf);
                    }
                };
            }
        };
        cr.accept(cv, 0);
        if (replaced[0] == 0) {
            throw new IllegalStateException("getHardwareAddress() call not found in " + in);
        }
        Files.createDirectories(out.getParent());
        Files.write(out, cw.toByteArray());
    }
}

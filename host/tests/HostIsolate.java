import com.shield.app.hal.Isolate;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Does the work of JavaService on a computer, for the tests. The code is a jar instead of a dex. */
public class HostIsolate {
    private static final class Code extends ClassLoader {
        private final Map<String, byte[]> classes = new HashMap<>();

        Code(byte[] jar, ClassLoader parent) throws Exception {
            super(parent);
            ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(jar));
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                z.transferTo(o);
                classes.put(e.getName(), o.toByteArray());
            }
        }

        @Override
        protected Class<?> findClass(String n) throws ClassNotFoundException {
            byte[] d = classes.get(n.replace('.', '/') + ".class");
            if (d == null) throw new ClassNotFoundException(n);
            return defineClass(n, d, 0, d.length);
        }
    }

    public static void main(String[] a) throws Exception { Isolate.serve(System.in, new java.io.FileOutputStream(java.io.FileDescriptor.out), Code::new); }
}

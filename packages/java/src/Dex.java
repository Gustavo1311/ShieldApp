import com.android.tools.r8.ByteDataView;
import com.android.tools.r8.ClassFileResourceProvider;
import com.android.tools.r8.CompilationMode;
import com.android.tools.r8.D8;
import com.android.tools.r8.D8Command;
import com.android.tools.r8.DexIndexedConsumer;
import com.android.tools.r8.Diagnostic;
import com.android.tools.r8.DiagnosticsHandler;
import com.android.tools.r8.ProgramResource;
import com.android.tools.r8.origin.Origin;

import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Turns Java classes into code for Android. */
final class Dex {
    private Dex() {}

    static byte[] convert(Map<String, byte[]> classes, Map<String, byte[]> library) throws Exception {
        byte[][] dex = new byte[1][];
        D8Command.Builder b = D8Command.builder(new DiagnosticsHandler() {
            @Override public void warning(Diagnostic d) {}
            @Override public void info(Diagnostic d) {}
        });
        b.setMinApiLevel(26).setMode(CompilationMode.RELEASE).addLibraryResourceProvider(new ClassFileResourceProvider() {
            @Override
            public Set<String> getClassDescriptors() {
                Set<String> s = new HashSet<>();
                for (String n : library.keySet()) if (!classes.containsKey(n)) s.add("L" + n + ";");
                return s;
            }

            @Override
            public ProgramResource getProgramResource(String type) {
                byte[] d = library.get(type.substring(1, type.length() - 1));
                return d == null ? null : ProgramResource.fromBytes(Origin.unknown(), ProgramResource.Kind.CF, d, Collections.singleton(type));
            }
        }).setProgramConsumer(new DexIndexedConsumer.ForwardingConsumer(null) {
            @Override
            public void accept(int file, ByteDataView data, Set<String> types, DiagnosticsHandler h) {
                if (file > 0) throw new IllegalStateException("too many methods");
                dex[0] = data.copyByteData();
            }
        });
        for (byte[] c : classes.values()) b.addClassProgramData(c, Origin.unknown());
        System.setProperty("com.android.tools.r8.disableApiModeling", "1");  // its data would double the size of the package
        D8.run(b.build());
        return dex[0];
    }
}

package dev.nativebridge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.List;
import org.junit.Test;

public class BootstrapTest {
    /** Stands for a game class at run time. */
    @SuppressWarnings("unused")
    public static class Runtime implements Comparable<Runtime> {
        public int f_1;

        public static Runtime m_1(Runtime other, int[] numbers) {
            return other;
        }

        @Override
        public int compareTo(Runtime o) {
            return 0;
        }
    }

    private static final String RUNTIME = Runtime.class.getName().replace('.', '/');
    private static final List<ClassLoader> LOADERS = List.of(BootstrapTest.class.getClassLoader());
    private static final String[] MAPPINGS = {
        "C\tgame/Named\t" + RUNTIME,
        "M\tgame/Named\tcreate\t(Lgame/Named;[I)Lgame/Named;\tm_1",
        "F\tgame/Named\tcount\tI\tf_1",
    };

    private static List<String> verify(String api) throws IOException {
        return ApiVerifier.verify(new BufferedReader(new StringReader(api)), LOADERS, MAPPINGS);
    }

    @Test
    public void verifierFindsMappedAndInheritedMembers() throws IOException {
        assertEquals(List.of(), verify("C\tgame/Named\n"
                + "M\tcreate\t(Lgame/Named;[I)Lgame/Named;\ts\n"
                + "M\t<init>\t()V\ti\n"
                + "M\tcompareTo\t(Ljava/lang/Object;)I\ti\n"
                + "M\thashCode\t()I\ti\n"
                + "F\tcount\tI\ti\n"));
    }

    @Test
    public void verifierNamesWhatIsMissing() throws IOException {
        List<String> problems = verify("C\tgame/Named\nM\tcreate\t(Lgame/Named;[I)Lgame/Named;\ti\nF\tcount\tJ\ti\nC\tgame/Gone\nM\tx\t()V\ti\n");
        assertEquals(problems.toString(), 3, problems.size());
        assertTrue(problems.get(0), problems.get(0).contains("game/Named.create")); // static at run time
        assertTrue(problems.get(1), problems.get(1).contains("game/Named.count"));
        assertEquals("missing class game/Gone", problems.get(2));
    }

    @Test
    public void probeLooksAtTheRunningNames() throws IOException {
        NamespaceProbe probe = new NamespaceProbe(LOADERS);
        assertTrue(probe.usesRuntimeNames("t", List.of(MAPPINGS[0], MAPPINGS[1]), MAPPINGS));
        String[] reversed = {"C\t" + RUNTIME + "\tgame/Obfuscated"};
        assertFalse(probe.usesRuntimeNames("t", List.of(reversed), reversed));
        String[] unknown = {"C\ta/A\tb/B"};
        try {
            probe.usesRuntimeNames("t", List.of(unknown), unknown);
            fail("guessed");
        } catch (UnsatisfiedLinkError expected) {
            // neither name exists
        }
    }

    @Test
    public void missingMetadataIsExplained() {
        try {
            NativeBridge.load(BootstrapTest.class, "nothing");
            fail("loaded nothing");
        } catch (UnsatisfiedLinkError e) {
            assertTrue(e.getMessage(), e.getMessage().contains("META-INF/nativebridge/nothing/manifest.properties"));
        }
    }
}

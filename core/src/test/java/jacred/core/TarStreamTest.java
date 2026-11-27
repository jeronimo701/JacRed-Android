package jacred.core;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public class TarStreamTest {
    private byte[] fixture(String name) throws IOException {
        return Files.readAllBytes(Paths.get("../app/src/androidTest/assets/"+name));
    }
    @Test public void readsIndependentUstarPaxAndGnuFixtures() throws Exception {
        for(String name:Arrays.asList("snapshot-ustar.tar","snapshot-pax.tar","snapshot-gnu.tar")) {
            List<String> seen=new ArrayList<>();
            TarStream.read(new ByteArrayInputStream(fixture(name)),(path,data,size)->{
                seen.add(path);assertEquals(size,data.readAllBytes().length);
            });
            assertEquals(2,seen.size());assertTrue(seen.get(1).startsWith("Data/fdb/"));
        }
    }
    @Test public void rejectsTruncationChecksumAndSymlinks() throws Exception {
        byte[] valid=fixture("snapshot-ustar.tar"),bad=valid.clone();bad[0]^=1;
        for(byte[] bytes:Arrays.asList(bad,Arrays.copyOf(valid,700),fixture("snapshot-link.tar"))) {
            try { TarStream.read(new ByteArrayInputStream(bytes),(path,data,size)->{});fail(); }
            catch(IOException expected) {}
        }
    }
    @Test public void rejectsUnsafePaths() throws Exception {
        for(String path:Arrays.asList("../x","Data/../x","/etc/x","C:/x","Data\\..\\x")) {
            try { TarStream.safeName(path);fail(); } catch(IOException expected) {}
        }
        TarStream.safeName("./Data/fdb/ab/123");
    }
}

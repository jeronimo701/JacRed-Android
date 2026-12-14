package jacred.core;

import org.junit.Test;
import static org.junit.Assert.*;

public class VideoQualityTest {
    @Test public void parsesNumbersAndFormattedMetadata() {
        assertEquals(480,VideoQuality.metadata("480"));
        assertEquals(720,VideoQuality.metadata("720p"));
        assertEquals(1080,VideoQuality.metadata("1920×1080"));
        assertEquals(2160,VideoQuality.metadata("4K"));
        assertEquals(0,VideoQuality.metadata("WEB-DLRip"));
    }

    @Test public void titlesRequireClearEvidenceAndNotAFormatOrArbitraryNumber() {
        assertEquals(480,VideoQuality.title("Title [480p / WEB-DLRip]"));
        assertEquals(720,VideoQuality.title("Title (1280x720)"));
        assertEquals(2160,VideoQuality.title("Title [4K]"));
        assertEquals(0,VideoQuality.title("Title / WEB-DLRip 480 MB"));
        assertEquals(0,VideoQuality.title("Title / WEB-DLRip"));
    }
}

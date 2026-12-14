package jacred.core;
import org.junit.Test;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class SearchFailoverTest {
    @Test public void native404AndBadPayloadAndTimeoutRetryOnce() throws Exception {
        for (IOException cause : List.of(new SearchFailover.HttpFailure(404,"Native"), new IOException("malformed JSON"), new SocketTimeoutException())) {
            AtomicInteger calls = new AtomicInteger();
            String value = SearchFailover.search(() -> { throw cause; }, () -> { calls.incrementAndGet(); return "Jackett"; }, () -> {});
            assertEquals("Jackett", value);
            assertEquals(1,calls.get());
        }
    }
    @Test public void successfulEmptyResultDoesNotRetry() throws Exception {
        assertEquals(List.of(), SearchFailover.search(List::of, () -> { fail(); return List.of(); }, () -> {}));
    }
    @Test public void cancelAndAuthAndExplicitJackettDoNotRetry() {
        for (IOException cause : List.of(new InterruptedIOException(),new SearchFailover.HttpFailure(401,"native"),new SearchFailover.HttpFailure(403,"native"))) {
            assertSame(cause, assertThrows(IOException.class, () ->
                    SearchFailover.search(() -> { throw cause; }, () -> { fail();return ""; }, () -> {})));
        }
        assertThrows(IOException.class, () -> SearchFailover.search(() -> { throw new IOException(); }, null, () -> {}));
        AtomicInteger checks = new AtomicInteger();
        assertThrows(InterruptedIOException.class, () -> SearchFailover.search(
                () -> {throw new SearchFailover.HttpFailure(404,"native");},
                () -> {fail(); return "";}, () -> {if(checks.incrementAndGet()==2)throw new InterruptedIOException();}));
    }
    @Test public void doubleFailureExitsAndRetainsOriginal() {
        IOException first = new SearchFailover.HttpFailure(404,"Native");
        IOException second = new IOException("Jackett");
        assertSame(second,assertThrows(IOException.class, () ->
                SearchFailover.search(() -> {throw first;}, () -> {throw second;}, () -> {})));
        assertArrayEquals(new Throwable[]{first}, second.getSuppressed());
    }
}

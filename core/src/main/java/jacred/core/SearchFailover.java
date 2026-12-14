package jacred.core;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import javax.net.ssl.SSLException;

/** One retry through a separately selected compatible search provider. */
public final class SearchFailover {
    private SearchFailover() {}

    @FunctionalInterface public interface Attempt<T> { T run() throws IOException; }
    @FunctionalInterface public interface Check { void run() throws IOException; }

    public static final class HttpFailure extends IOException {
        public final int status;
        public HttpFailure(int status, String message) { super(message); this.status = status; }
    }

    private static boolean retryable(IOException error) {
        if (error instanceof HttpFailure) {
            int s = ((HttpFailure) error).status;
            return s == 404 || s == 405 || s == 408 || s == 410 || s == 415 ||
                   s == 422 || s == 429 || (s >= 500 && s <= 599);
        }
        if (error instanceof SSLException) return false;
        return !(error instanceof InterruptedIOException) || error instanceof SocketTimeoutException;
    }

    public static <T> T search(Attempt<T> primary, Attempt<T> fallback, Check check) throws IOException {
        check.run();
        try {
            return primary.run();
        } catch (IOException first) {
            check.run();
            if (fallback == null || !retryable(first)) throw first;
            try {
                return fallback.run();
            } catch(IOException second) {
                check.run();
                if (first != second) second.addSuppressed(first);
                throw second;
            }
        }
    }
}

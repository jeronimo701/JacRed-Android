package jacred.core;
import org.junit.Test;
import static org.junit.Assert.*;
public class QueryTest {
 @Test public void idsAndBrowserLinks(){assertEquals("kp178707",Query.normalize("https://www.kinopoisk.ru/series/178707/?socialAlias=test"));assertEquals("tt0133093",Query.normalize("https://m.imdb.com/title/tt0133093/?ref_=x"));assertEquals("kp123",Query.normalize("KP123"));}
 @Test public void unicodeAndFts(){assertEquals("ежик в тумане",Query.text("Ёжик — в тумане"));assertEquals("ежик* туман*",Query.fts("Ёжик туман"));assertEquals("matrix* or* delete*",Query.fts("matrix OR \"delete\""));}
 @Test public void serverRejectsCredentialUrls(){for(String value:new String[]{"https://user:password@example.org","https://example.org?apikey=secret","file:///tmp/x","https://example.org#secret"}){try{Query.base(value);fail(value);}catch(IllegalArgumentException expected){}}assertEquals("https://example.org/path",Query.base("https://example.org/path/"));}
 @Test public void doesNotLeakArbitraryBrowserUrls(){try{Query.normalize("https://imdb.com.evil.test/title/tt0133093/");fail();}catch(IllegalArgumentException expected){}assertEquals("Фильм 2026",Query.normalize(" Фильм 2026 "));}
 @Test public void magnetParametersDoNotCreateDuplicates(){assertEquals(Query.linkKey("magnet:?xt=urn:btih:0123456789012345678901234567890123456789&dn=A"),Query.linkKey("magnet:?xt=urn:btih:0123456789012345678901234567890123456789&dn=B"));}
 @Test public void credentialDownloadLinksAreNotExported(){assertFalse(Query.transferable("https://server.example/dl?apikey=private"));assertFalse(Query.transferable("https://user:secret@example.org/file.torrent"));assertTrue(Query.transferable("https://example.org/file.torrent"));assertTrue(Query.transferable("magnet:?xt=urn:btih:0123456789012345678901234567890123456789"));}
}

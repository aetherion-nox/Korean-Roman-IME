package io.github.aetherionnox.koreanroman.desktop;
import org.junit.Test;
import static org.junit.Assert.*;
import java.util.List;
public class WindowsUpdatesTest {
    private WindowsUpdates.Release release(String tag,boolean pre,boolean draft,boolean exe) {
        return new WindowsUpdates.Release(tag,pre,draft,exe?List.of("Korean-Roman-IME-Windows-"+tag.substring("windows-".length())+"-x64-Setup.exe"):List.of());
    }
    @Test public void channelsAndVersionsAreIndependent() {
        var stable=release("windows-v1.2.1",false,false,true);
        var pre=release("windows-v1.3.0-beta.10",true,false,true);
        var latest=WindowsUpdates.latest(List.of(stable,pre,release("windows-v1.3.0-beta.2",true,false,true),release("windows-v9.0.0",false,true,true),release("windows-v8.0.0",false,false,false),new WindowsUpdates.Release("v9.0.0",false,false,List.of("app.apk"))));
        assertEquals(stable,latest.stable()); assertEquals(pre,latest.preview());
        assertTrue(WindowsUpdates.compare("windows-v1.2.1","1.2.1-beta.1")>0);
        assertTrue(WindowsUpdates.compare("windows-v1.3.0-beta.10","windows-v1.3.0-beta.2")>0);
    }
}

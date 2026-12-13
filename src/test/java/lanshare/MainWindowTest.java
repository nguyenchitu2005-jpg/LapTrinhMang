package lanshare;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.List;
import lanshare.MainWindow.NetFile;
import lanshare.Protocol.FileInfo;
import org.junit.jupiter.api.Test;

class MainWindowTest {
    @Test
    void gopCungNoiDungKhacTen() {
        FileInfo a = new FileInfo("aa", "a.txt", 5);
        FileInfo renamed = new FileInfo("aa", "ten khac.txt", 5);
        FileInfo b = new FileInfo("bb", "b.txt", 9);
        assertEquals(
                List.of(new NetFile("aa", "a.txt", 5, 2, true), new NetFile("bb", "b.txt", 9, 1, false)),
                MainWindow.merge(List.of(a), List.of(List.of(renamed, b), List.of(a), List.of())));
    }

    @Test
    void docIp() throws IOException {
        assertEquals("192.168.1.20", MainWindow.parseIp(" 192.168.1.20 ").getHostAddress());
        for (String bad : new String[] {"", "1.2.3", "1.2.3.4.", "1.2.3.256", "1.2.3.4.5", "may-a", "::1"}) {
            assertThrows(IOException.class, () -> MainWindow.parseIp(bad), bad);
        }
    }
}

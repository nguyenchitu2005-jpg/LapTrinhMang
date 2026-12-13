package lanshare;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.file.Path;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

public final class App {
    private App() {}

    /** Tham số (không bắt buộc): thư mục dữ liệu. Dùng thư mục khác nhau để chạy nhiều cửa sổ trên một máy. */
    public static void main(String[] args) throws Exception {
        UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        Path dir = args.length > 0 ? Path.of(args[0]) : Path.of(System.getProperty("user.home"), "LanShare");
        try {
            Store store = new Store(dir);
            PeerServer server = new PeerServer(store);
            String name = hostName();
            Discovery discovery = new Discovery(name, server.port());
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                discovery.close(); // gửi BYE để máy khác biết ngay
                try {
                    server.close();
                    store.close();
                } catch (IOException e) {
                    System.err.println("Lỗi khi đóng: " + e);
                }
            }));
            String title = "LanShare - " + name + " - cổng " + server.port();
            SwingUtilities.invokeLater(() -> new MainWindow(title, store, discovery).setVisible(true));
        } catch (IOException e) {
            JOptionPane.showMessageDialog(null, "Không khởi động được:\n" + e.getMessage(), "LanShare",
                    JOptionPane.ERROR_MESSAGE);
            System.exit(1);
        }
    }

    private static String hostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException e) {
            return "Không rõ tên";
        }
    }
}

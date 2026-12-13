package lanshare;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.util.List;
import java.util.function.Function;
import javax.swing.JComponent;
import javax.swing.UIManager;

/** Danh sách máy đang online trên cột tối. Ô màu trước tên trùng với màu của máy đó trên bản đồ mảnh. */
final class PeerList extends JComponent {
    private static final int ROW = 48;

    private final Function<String, Color> colors;
    private List<Peer> peers = List.of();

    PeerList(Function<String, Color> colors) { this.colors = colors; }

    void show(List<Peer> newPeers) {
        peers = newPeers;
        setPreferredSize(new Dimension(0, Math.max(1, peers.size()) * ROW));
        revalidate();
        repaint();
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = Theme.smooth(graphics);
        Font font = UIManager.getFont("Label.font");
        g.setFont(font);
        FontMetrics text = g.getFontMetrics();
        if (peers.isEmpty()) {
            g.setColor(Theme.ON_INK_MUTED);
            g.drawString("Chưa thấy máy nào.", 0, text.getAscent() + 4);
            g.drawString("Đợi vài giây hoặc thêm IP.", 0, text.getAscent() + 4 + text.getHeight());
        }
        int y = 4;
        for (Peer p : peers) {
            g.setColor(colors.apply(Download.label(p)));
            g.fillRect(0, y + 4, 12, 12);
            g.setColor(Color.WHITE);
            g.setFont(font);
            g.drawString(p.name(), 22, y + text.getAscent());
            g.setColor(Theme.ON_INK_MUTED);
            g.setFont(font.deriveFont(12f));
            g.drawString(p.address().getAddress().getHostAddress() + ":" + p.address().getPort(), 22,
                    y + text.getAscent() + text.getHeight() - 1);
            y += ROW;
        }
        g.dispose();
    }
}

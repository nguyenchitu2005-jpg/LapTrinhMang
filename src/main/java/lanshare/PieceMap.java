package lanshare;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.swing.JComponent;
import javax.swing.UIManager;

/** Bản đồ mảnh của một lượt tải: mỗi ô là một mảnh, tô màu theo máy đã gửi nó. */
final class PieceMap extends JComponent {
    /** Bảng màu Okabe-Ito: người mù màu vẫn phân biệt được. Quá 7 máy thì màu lặp lại. */
    private static final Color[] COLORS = {new Color(0x0072B2), new Color(0xE69F00), new Color(0x009E73),
        new Color(0xD55E00), new Color(0xCC79A7), new Color(0x56B4E9), new Color(0xF0E442)};
    private static final Color BEFORE = new Color(0x707070);
    private static final Color MISSING = new Color(0xDDDDDD);

    private String[] sources = {};
    private Object owner;
    private final Map<String, Color> colors = new LinkedHashMap<>(); // giữ màu cố định khi có thêm máy

    PieceMap() { setPreferredSize(new Dimension(0, 90)); }

    /** newOwner là lượt tải đang hiện; đổi lượt tải thì chia màu lại từ đầu. */
    void show(Object newOwner, String[] newSources) {
        if (newOwner == owner && Arrays.equals(newSources, sources)) return;
        if (newOwner != owner) colors.clear();
        owner = newOwner;
        sources = newSources;
        for (String s : sources) {
            if (s != null && !s.equals(Download.BEFORE)) colors.computeIfAbsent(s, k -> COLORS[colors.size() % COLORS.length]);
        }
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        if (sources.length == 0) return;
        g.setFont(UIManager.getFont("Label.font"));
        FontMetrics text = g.getFontMetrics();
        int x = 8;
        for (Map.Entry<String, Color> e : colors.entrySet()) x = legend(g, text, x, e.getKey(), e.getValue());
        if (Arrays.asList(sources).contains(Download.BEFORE)) x = legend(g, text, x, "Đã có từ trước", BEFORE);
        legend(g, text, x, "Chưa có", MISSING);

        int top = text.getHeight() + 8;
        int width = getWidth() - 16;
        int height = getHeight() - top - 4;
        if (width <= 0 || height <= 0) return;
        int side = cellSide(sources.length, width, height);
        int columns = width / side;
        int cells = (int) Math.min(sources.length, (long) columns * (height / side));
        int gap = side > 3 ? 1 : 0;
        for (int c = 0; c < cells; c++) { // tệp quá nhiều mảnh thì một ô đại diện cho vài mảnh liền nhau
            String s = sources[(int) ((long) c * sources.length / cells)];
            g.setColor(s == null ? MISSING : colors.getOrDefault(s, BEFORE));
            g.fillRect(8 + c % columns * side, top + c / columns * side, side - gap, side - gap);
        }
    }

    /** Cạnh ô lớn nhất (tối đa 16 px) để đủ chỗ cho n ô; 1 nếu kiểu gì cũng không đủ. */
    static int cellSide(int n, int width, int height) {
        int side = Math.min(16, Math.min(width, height));
        while (side > 1 && (long) (width / side) * (height / side) < n) side--;
        return side;
    }

    private int legend(Graphics g, FontMetrics text, int x, String label, Color color) {
        g.setColor(color);
        g.fillRect(x, 5, 10, 10);
        g.setColor(getForeground());
        g.drawString(label, x + 14, 2 + text.getAscent());
        return x + 14 + text.stringWidth(label) + 16;
    }
}

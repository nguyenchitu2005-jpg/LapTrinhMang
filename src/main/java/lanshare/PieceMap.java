package lanshare;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import javax.swing.JComponent;
import javax.swing.UIManager;

/** Bản đồ mảnh của một lượt tải: mỗi ô là một mảnh, tô màu theo máy đã gửi nó. Phía trên ghi mỗi máy góp bao nhiêu. */
final class PieceMap extends JComponent {
    /**
     * Dựa trên bảng Okabe-Ito để người mù màu phân biệt được, chỉnh sáng để thấy rõ cả trên nền trắng lẫn cột tối.
     * shortcut: quá 7 máy thì màu lặp lại, thêm màu hoặc hoa văn nếu nhóm máy lớn hơn.
     */
    private static final Color[] COLORS = {new Color(0x2E8BD0), new Color(0xE69F00), new Color(0x12A37C),
        new Color(0xE0602A), new Color(0xCC79A7), new Color(0x8CCBEE), new Color(0xE3D335)};
    private static final Color BEFORE = new Color(0x7C8884);
    private static final Color MISSING = new Color(0xE4E9E7);
    private static final int MAX_SIDE = 22;

    private final Map<String, Color> colors = new HashMap<>();
    private String[] sources = {};
    private Map<String, Long> bytes = Map.of();

    PieceMap() { setPreferredSize(new Dimension(0, 150)); }

    /** Màu của một máy, cố định trong suốt lần chạy chương trình. */
    Color color(String source) {
        return colors.computeIfAbsent(source, k -> COLORS[colors.size() % COLORS.length]);
    }

    void show(String[] newSources, Map<String, Long> newBytes) {
        if (Arrays.equals(newSources, sources)) return;
        sources = newSources;
        bytes = newBytes;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        if (sources.length == 0) return;
        Graphics2D g = Theme.smooth(graphics);
        Point at = new Point(10, 0);
        bytes.forEach((name, n) -> legend(g, at, name, MainWindow.sizeText(n), color(name)));
        long before = Arrays.stream(sources).filter(Download.BEFORE::equals).count();
        if (before > 0) legend(g, at, "Có từ trước", before + " mảnh", BEFORE);
        long missing = Arrays.stream(sources).filter(s -> s == null).count();
        if (missing > 0) legend(g, at, "Chưa có", missing + " mảnh", MISSING);

        int top = at.y + 32;
        int width = getWidth() - 10;
        int height = getHeight() - top;
        if (width > 0 && height > 0) paintPieces(g, 10, top, width, height);
        g.dispose();
    }

    private void paintPieces(Graphics2D g, int left, int top, int width, int height) {
        int side = cellSide(sources.length, width, height);
        int cells = (int) Math.min(sources.length, (long) (width / side) * (height / side));
        int rows = (cells + width / side - 1) / (width / side);
        int columns = (cells + rows - 1) / rows; // dồn đều các hàng để không thừa một hàng lẻ
        int gap = side > 3 ? 1 : 0;
        for (int c = 0; c < cells; c++) { // tệp quá nhiều mảnh thì một ô đại diện cho vài mảnh liền nhau
            String s = sources[(int) ((long) c * sources.length / cells)];
            int from = width * (c % columns) / columns;
            int to = width * (c % columns + 1) / columns;
            g.setColor(s == null ? MISSING : s.equals(Download.BEFORE) ? BEFORE : color(s));
            g.fillRect(left + from, top + c / columns * side, to - from - gap, side - gap);
        }
    }

    /** Cạnh ô lớn nhất để đủ chỗ cho n ô; 1 nếu kiểu gì cũng không đủ. */
    static int cellSide(int n, int width, int height) {
        int side = Math.min(MAX_SIDE, Math.min(width, height));
        while (side > 1 && (long) (width / side) * (height / side) < n) side--;
        return side;
    }

    /** Vẽ một mục chú thích tại at rồi dời at sang phải; hết chỗ thì xuống dòng. */
    private void legend(Graphics2D g, Point at, String name, String amount, Color color) {
        Font plain = UIManager.getFont("Label.font");
        Font bold = plain.deriveFont(Font.BOLD);
        int nameWidth = g.getFontMetrics(plain).stringWidth(name) + 24;
        int total = nameWidth + g.getFontMetrics(bold).stringWidth(amount);
        if (at.x > 10 && at.x + total > getWidth()) at.setLocation(10, at.y + 24);
        int baseline = at.y + g.getFontMetrics(plain).getAscent() + 2;
        g.setColor(color);
        g.fillRect(at.x, baseline - 11, 12, 12);
        g.setColor(Theme.MUTED);
        g.setFont(plain);
        g.drawString(name, at.x + 18, baseline);
        g.setColor(Theme.INK);
        g.setFont(bold);
        g.drawString(amount, at.x + nameWidth, baseline);
        at.x += total + 24;
    }
}

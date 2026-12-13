package lanshare;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.RowSorter;
import javax.swing.SortOrder;
import javax.swing.SwingConstants;
import javax.swing.UIManager;
import javax.swing.plaf.FontUIResource;
import javax.swing.plaf.basic.BasicSplitPaneUI;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableModel;
import javax.swing.text.StyleContext;

/** Màu, phông chữ và các thành phần vẽ riêng của giao diện. Không chứa logic chương trình. */
final class Theme {
    static final Color INK = new Color(0x12302B);
    static final Color ACCENT = new Color(0x0F7B6C);
    /** Màu chữ trạng thái: đủ tương phản cả trên nền dòng đang chọn. */
    static final Color GOOD = new Color(0x0A5F53);
    static final Color WARM = new Color(0x9A3B06);
    static final Color DANGER = new Color(0xB3261E);
    static final Color MUTED = new Color(0x55655F);
    static final Color ON_INK_MUTED = new Color(0xA9C4BB);
    static final Color LINE = new Color(0xDDE4E1);
    private static final Color SELECTED = new Color(0xD3EAE4);
    private static final Color DISABLED = new Color(0x85938E);

    private Theme() {}

    /** Gọi trước khi tạo cửa sổ. */
    static void install() throws ReflectiveOperationException, javax.swing.UnsupportedLookAndFeelException {
        UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        // Lấy qua StyleContext để ký tự không có trong Segoe UI vẫn hiện bằng phông khác.
        FontUIResource font = new FontUIResource(StyleContext.getDefaultStyleContext().getFont("Segoe UI", Font.PLAIN, 14));
        for (Object key : List.copyOf(UIManager.getLookAndFeelDefaults().keySet())) {
            if (key.toString().endsWith(".font")) UIManager.put(key, font);
        }
    }

    /** Bản sao của g có khử răng cưa; người gọi phải dispose(). */
    static Graphics2D smooth(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        if (Toolkit.getDefaultToolkit().getDesktopProperty("awt.font.desktophints") instanceof Map<?, ?> hints) {
            g2.addRenderingHints(hints);
        }
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        return g2;
    }

    /** PRIMARY là hành động chính của một phần, ON_DARK dùng trên cột bên trái. */
    enum Kind { PRIMARY, PLAIN, ON_DARK }

    static final class Button extends JButton {
        private final Kind kind;

        Button(String text, Kind kind) {
            super(text);
            this.kind = kind;
            if (kind == Kind.PRIMARY) setFont(getFont().deriveFont(Font.BOLD));
            setContentAreaFilled(false);
            setOpaque(false);
            setRolloverEnabled(true);
        }

        @Override
        public Dimension getPreferredSize() {
            FontMetrics text = getFontMetrics(getFont());
            return new Dimension(text.stringWidth(getText()) + 28, text.getHeight() + 12);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = smooth(g);
            boolean active = isEnabled() && (getModel().isPressed() || getModel().isRollover());
            boolean filled = kind == Kind.PRIMARY && isEnabled();
            Color fill = switch (kind) {
                case PRIMARY -> !isEnabled() ? Color.WHITE : active ? GOOD : ACCENT;
                case PLAIN -> active ? SELECTED : Color.WHITE;
                case ON_DARK -> active ? GOOD : INK;
            };
            Color text = kind == Kind.ON_DARK || filled ? Color.WHITE : isEnabled() ? INK : DISABLED;
            g2.setColor(fill);
            g2.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 6, 6);
            g2.setColor(isFocusOwner() ? text : filled ? fill : kind == Kind.ON_DARK ? MUTED : LINE);
            int inset = isFocusOwner() ? 2 : 0; // viền trong để thấy được cả trên nền xanh
            g2.drawRoundRect(inset, inset, getWidth() - 1 - 2 * inset, getHeight() - 1 - 2 * inset, 6, 6);
            g2.setColor(text);
            FontMetrics m = g2.getFontMetrics();
            g2.drawString(getText(), (getWidth() - m.stringWidth(getText())) / 2, (getHeight() - m.getHeight()) / 2 + m.getAscent());
            g2.dispose();
        }
    }

    /** Ô nhập có lời nhắc mờ khi trống. */
    static final class Field extends JTextField {
        private final String hint;

        Field(String hint, int columns) {
            super(columns);
            this.hint = hint;
            getAccessibleContext().setAccessibleName(hint);
            setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE),
                    BorderFactory.createEmptyBorder(5, 8, 5, 8)));
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (!getText().isEmpty()) return;
            Graphics2D g2 = smooth(g);
            g2.setColor(MUTED);
            g2.drawString(hint, getInsets().left, getBaseline(getWidth(), getHeight()));
            g2.dispose();
        }
    }

    /** Bảng không kẻ ô, có lời nhắc khi trống và tooltip cho ô bị cắt chữ. */
    static final class Table extends JTable {
        private final String hint;

        Table(TableModel model, String hint) {
            super(model);
            this.hint = hint;
            setRowHeight(34);
            setShowGrid(false);
            setIntercellSpacing(new Dimension());
            setFillsViewportHeight(true);
            setForeground(INK);
            setBackground(Color.WHITE);
            setSelectionForeground(INK);
            setSelectionBackground(SELECTED);
            setDefaultRenderer(Boolean.class, new DefaultTableCellRenderer() {
                @Override
                protected void setValue(Object value) {
                    setText(Boolean.TRUE.equals(value) ? "✓ Có" : "");
                    setForeground(GOOD);
                }
            });
            getTableHeader().setDefaultRenderer(new Header());
            getTableHeader().setBackground(Color.WHITE);
        }

        @Override
        public Component prepareRenderer(TableCellRenderer renderer, int row, int column) {
            Component c = super.prepareRenderer(renderer, row, column);
            if (c instanceof JComponent j) j.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));
            return c;
        }

        @Override
        public String getToolTipText(MouseEvent e) {
            int row = rowAtPoint(e.getPoint());
            int column = columnAtPoint(e.getPoint());
            if (row < 0 || column < 0) return null;
            return prepareRenderer(getCellRenderer(row, column), row, column) instanceof JLabel l && !l.getText().isBlank()
                    ? l.getText() : null;
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (getRowCount() > 0) return;
            Graphics2D g2 = smooth(g);
            g2.setColor(MUTED);
            g2.drawString(hint, 10, g2.getFontMetrics().getAscent() + 10);
            g2.dispose();
        }
    }

    private static final class Header extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus,
                                                       int row, int column) {
            super.getTableCellRendererComponent(table, value, false, false, row, column);
            String arrow = "";
            RowSorter<?> sorter = table.getRowSorter();
            if (sorter != null && !sorter.getSortKeys().isEmpty()) {
                RowSorter.SortKey key = sorter.getSortKeys().getFirst();
                if (key.getColumn() == table.convertColumnIndexToModel(column) && key.getSortOrder() != SortOrder.UNSORTED) {
                    arrow = key.getSortOrder() == SortOrder.ASCENDING ? " ▲" : " ▼";
                }
            }
            setText(value + arrow);
            setFont(table.getFont().deriveFont(Font.BOLD, 12f));
            setForeground(MUTED);
            setBackground(Color.WHITE);
            Class<?> type = table.getColumnClass(column);
            setHorizontalAlignment(type == Long.class || type == Integer.class && sorter != null
                    ? SwingConstants.RIGHT : SwingConstants.LEFT);
            setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, LINE),
                    BorderFactory.createEmptyBorder(6, 10, 6, 10)));
            return this;
        }
    }

    /** Thanh tiến độ trong ô bảng, số phần trăm nằm bên phải. */
    static final class ProgressCell extends DefaultTableCellRenderer {
        private int percent;

        @Override
        protected void setValue(Object value) {
            percent = (Integer) value;
            setText(percent + "%");
            setHorizontalAlignment(RIGHT);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = smooth(g);
            int width = getWidth() - 20 - 44; // chừa chỗ cho "100%"
            int top = getHeight() / 2 - 4;
            g2.setColor(LINE);
            g2.fillRect(10, top, width, 8);
            g2.setColor(ACCENT);
            g2.fillRect(10, top, width * percent / 100, 8);
            g2.dispose();
        }
    }

    /** Một phần của cửa sổ: tiêu đề bên trái, các nút bên phải, nội dung bên dưới. */
    static JPanel section(String title, JComponent content, Component... actions) {
        JLabel label = label(title, Font.BOLD, 17f, INK);
        label.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 6)); // trái: thẳng hàng với chữ trong bảng
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        right.setOpaque(false);
        right.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, -8)); // bỏ khoảng thừa của FlowLayout ở mép phải
        for (Component a : actions) right.add(a);
        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.setPreferredSize(new Dimension(0, 33)); // giữ nguyên chiều cao khi các nút ẩn đi
        head.add(label, BorderLayout.WEST);
        head.add(right, BorderLayout.CENTER);
        JPanel section = new JPanel(new BorderLayout(0, 8));
        section.setBackground(Color.WHITE);
        section.setBorder(BorderFactory.createEmptyBorder(14, 14, 12, 24));
        section.add(head, BorderLayout.NORTH);
        section.add(content, BorderLayout.CENTER);
        return section;
    }

    static JScrollPane scroll(JTable table) {
        JScrollPane pane = new JScrollPane(table);
        pane.setBorder(BorderFactory.createEmptyBorder());
        pane.getViewport().setBackground(Color.WHITE);
        return pane;
    }

    /** Hai phần trên dưới, kéo được, ngăn bằng một đường mảnh. */
    static JSplitPane split(JComponent top, JComponent bottom, int at) {
        JSplitPane pane = new JSplitPane(JSplitPane.VERTICAL_SPLIT, top, bottom);
        pane.setUI(new BasicSplitPaneUI());
        ((BasicSplitPaneUI) pane.getUI()).getDivider().setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, LINE));
        pane.setBorder(BorderFactory.createEmptyBorder());
        pane.setBackground(Color.WHITE);
        pane.setDividerSize(6);
        pane.setDividerLocation(at);
        pane.setResizeWeight(0.35);
        return pane;
    }

    static JLabel label(String text, int style, float size, Color color) {
        JLabel label = new JLabel(text);
        label.setFont(label.getFont().deriveFont(style, size));
        label.setForeground(color);
        return label;
    }
}

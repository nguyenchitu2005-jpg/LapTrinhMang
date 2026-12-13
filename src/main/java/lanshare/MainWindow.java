package lanshare;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.RowFilter;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.TableModelEvent;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import lanshare.Download.State;
import lanshare.Download.Status;
import lanshare.Protocol.FileInfo;

/** Cửa sổ chính. Việc mạng, băm và ghi đĩa chạy ở luồng khác; ở đây chỉ vẽ. */
public final class MainWindow extends JFrame {
    /** Một tệp trong mạng, đã gộp các máy có cùng nội dung. */
    record NetFile(String id, String name, long size, int sources, boolean local) {}

    private static final Pattern IPV4 = Pattern.compile("((25[0-5]|2[0-4]\\d|1\\d\\d|\\d?\\d)(\\.(?!$)|$)){4}");

    private final Store store;
    private final Discovery discovery;
    private final ScheduledExecutorService background = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("refresh").factory());

    private final DefaultTableModel fileModel = model(new String[] {"Tên tệp", "Kích thước", "Số máy khác có", "Máy này có"},
            String.class, Long.class, Integer.class, Boolean.class);
    private final DefaultTableModel downloadModel = model(
            new String[] {"Tên tệp", "Tiến độ", "Tốc độ", "Trạng thái"},
            String.class, Integer.class, String.class, String.class);
    private final JTable fileTable = new Theme.Table(fileModel, "Chưa máy nào chia sẻ tệp.");
    private final JTable downloadTable = new Theme.Table(downloadModel, "Chọn một tệp ở trên rồi bấm Tải.");

    private final JButton get = new Theme.Button("Tải", Theme.Kind.PRIMARY);
    private final JButton unshare = new Theme.Button("Ngừng chia sẻ", Theme.Kind.PLAIN);
    private final JButton pause = new Theme.Button("Tạm dừng", Theme.Kind.PLAIN);
    private final JButton resume = new Theme.Button("Tiếp tục", Theme.Kind.PRIMARY);
    private final JButton cancel = new Theme.Button("Hủy tải", Theme.Kind.PLAIN);
    private final PieceMap pieceMap = new PieceMap();
    private final PeerList peerList = new PeerList(pieceMap::color);
    private final JLabel message = new JLabel(" ");

    private List<Peer> shownPeers = List.of();
    private List<NetFile> shownFiles = List.of();
    private final List<Download> downloads = new ArrayList<>(); // cùng thứ tự với downloadModel

    /** Cổng được hiện ra để phân biệt nhiều cửa sổ trên một máy. */
    public MainWindow(String machine, int port, Store store, Discovery discovery) {
        super("LanShare - " + machine + " - cổng " + port);
        this.store = store;
        this.discovery = discovery;

        TableRowSorter<DefaultTableModel> sorter = new TableRowSorter<>(fileModel);
        fileTable.setRowSorter(sorter);
        fileTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        fileTable.setDefaultRenderer(Long.class, new DefaultTableCellRenderer() {
            @Override
            protected void setValue(Object value) {
                setHorizontalAlignment(RIGHT);
                setText(value == null ? "" : sizeText((Long) value));
            }
        });
        fileTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && get.isVisible()) get.doClick();
            }
        });
        downloadTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        downloadTable.getColumnModel().getColumn(1).setCellRenderer(new Theme.ProgressCell());
        downloadTable.getColumnModel().getColumn(3).setCellRenderer(new DefaultTableCellRenderer() {
            @Override
            protected void setValue(Object value) {
                String text = value.toString();
                setText(text);
                setForeground(text.startsWith("Lỗi") ? Theme.DANGER : text.startsWith("Đang chờ") ? Theme.WARM
                        : text.startsWith("Tạm dừng") ? Theme.MUTED : Theme.GOOD);
            }
        });
        int[] widths = {260, 300, 110, 160};
        for (int i = 0; i < widths.length; i++) downloadTable.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        int[] fileWidths = {260, 100, 130, 100};
        for (int i = 0; i < fileWidths.length; i++) fileTable.getColumnModel().getColumn(i).setPreferredWidth(fileWidths[i]);

        JButton share = new Theme.Button("Chia sẻ tệp…", Theme.Kind.PLAIN);
        share.addActionListener(e -> chooseAndShare());

        JScrollPane downloadScroll = Theme.scroll(downloadTable);
        JPanel downloadsPanel = new JPanel(new BorderLayout(0, 14));
        Runnable fit = () -> { // bảng cao vừa 1 đến 3 dòng, phần còn lại dành cho bản đồ mảnh
            int rows = Math.clamp(downloadModel.getRowCount(), 1, 3);
            downloadScroll.setPreferredSize(new Dimension(0,
                    downloadTable.getTableHeader().getPreferredSize().height + rows * downloadTable.getRowHeight() + 2));
            downloadsPanel.revalidate();
        };
        fit.run();
        downloadModel.addTableModelListener(e -> {
            if (e.getType() != TableModelEvent.UPDATE) fit.run();
        });
        downloadsPanel.setOpaque(false);
        downloadsPanel.add(downloadScroll, BorderLayout.NORTH);
        downloadsPanel.add(pieceMap, BorderLayout.CENTER);
        JSplitPane main = Theme.split(
                Theme.section("Tệp trong mạng", Theme.scroll(fileTable), filterField(sorter), share, unshare, get),
                Theme.section("Lượt tải", downloadsPanel, pause, resume, cancel), 250);

        message.setForeground(Theme.MUTED);
        message.setOpaque(true);
        message.setBackground(Color.WHITE);
        message.setBorder(BorderFactory.createEmptyBorder(0, 24, 8, 24));
        JPanel right = new JPanel(new BorderLayout());
        right.add(main, BorderLayout.CENTER);
        right.add(message, BorderLayout.SOUTH);
        add(sidebar(machine, port), BorderLayout.WEST);
        add(right, BorderLayout.CENTER);
        setSize(1120, 700);
        setMinimumSize(new Dimension(900, 600));
        setLocationRelativeTo(null);
        setDefaultCloseOperation(EXIT_ON_CLOSE);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent e) {
                fileTable.requestFocusInWindow(); // nếu không, nút đầu tiên sẽ có viền đậm như nút chính
            }
        });
        get.addActionListener(e -> downloadSelected());
        unshare.addActionListener(e -> unshareSelected());
        pause.addActionListener(e -> selectedDownload().pause());
        resume.addActionListener(e -> {
            Download d = selectedDownload();
            task(() -> {
                d.start();
                return null;
            }, x -> {});
        });
        cancel.addActionListener(e -> cancelSelected());
        fileTable.getSelectionModel().addListSelectionListener(e -> updateButtons());
        downloadTable.getSelectionModel().addListSelectionListener(e -> updateButtons());
        updateButtons();

        for (Manifest m : store.unfinished()) startDownload(() -> m);
        new Timer(500, e -> {
            showPeers();
            showDownloads();
        }).start();
        background.scheduleWithFixedDelay(this::refreshFiles, 0, 5, TimeUnit.SECONDS);
    }

    private static JTextField filterField(TableRowSorter<DefaultTableModel> sorter) {
        JTextField filter = new Theme.Field("Lọc theo tên tệp", 14);
        filter.getDocument().addDocumentListener(new DocumentListener() {
            private void apply() {
                sorter.setRowFilter(RowFilter.regexFilter("(?iu)" + Pattern.quote(filter.getText().strip()), 0));
            }

            @Override public void insertUpdate(DocumentEvent e) { apply(); }
            @Override public void removeUpdate(DocumentEvent e) { apply(); }
            @Override public void changedUpdate(DocumentEvent e) { apply(); }
        });
        return filter;
    }

    // ---- Thao tác của người dùng ----

    private void chooseAndShare() {
        JFileChooser chooser = new JFileChooser();
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path file = chooser.getSelectedFile().toPath();
        message.setText("Đang băm " + file.getFileName() + "…");
        task(() -> store.share(file), m -> {
            message.setText("Đang chia sẻ " + m.name());
            background.execute(this::refreshFiles);
        });
    }

    private void unshareSelected() {
        NetFile f = selectedFile();
        task(() -> {
            store.cancel(f.id());
            return null;
        }, x -> {
            message.setText("Đã ngừng chia sẻ " + f.name() + " (tệp trên đĩa vẫn còn)");
            background.execute(this::refreshFiles);
        });
    }

    private void downloadSelected() {
        NetFile f = selectedFile();
        for (int i = 0; i < downloads.size(); i++) {
            if (!downloads.get(i).id().equals(f.id())) continue;
            if (downloads.get(i).status().state() != State.DONE) {
                downloadTable.setRowSelectionInterval(i, i); // đang tải rồi
                return;
            }
            removeDownload(i); // đã tải xong nhưng tệp không còn: tải lại từ đầu
            break;
        }
        message.setText("Đang lấy thông tin " + f.name() + "…");
        Collection<Peer> peers = discovery.peers();
        startDownload(() -> Download.findManifest(f.id(), peers));
    }

    private void startDownload(Callable<Manifest> manifest) {
        task(() -> {
            Download d = new Download(manifest.call(), store, discovery::peers);
            d.start();
            return d;
        }, d -> {
            if (downloads.stream().anyMatch(x -> x.id().equals(d.id()))) { // bấm Tải hai lần liên tiếp
                d.pause();
                return;
            }
            downloads.add(d);
            downloadModel.addRow(cells(d.status()));
            downloadTable.setRowSelectionInterval(downloads.size() - 1, downloads.size() - 1); // để các nút dùng được ngay
            message.setText(" ");
            updateButtons();
        });
    }

    private void cancelSelected() {
        Download d = selectedDownload();
        if (d.status().state() != State.DONE && JOptionPane.showConfirmDialog(this,
                "Hủy lượt tải và xóa phần đã tải của " + d.status().name() + "?", "Hủy tải",
                JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
            return;
        }
        task(() -> {
            d.cancel();
            return null;
        }, x -> {
            int i = downloads.indexOf(d);
            if (i >= 0) removeDownload(i);
        });
    }

    private void removeDownload(int i) {
        downloads.remove(i);
        downloadModel.removeRow(i);
        updateButtons();
    }

    private void askIp() {
        String text = JOptionPane.showInputDialog(this, "Địa chỉ IP của máy kia (ví dụ 192.168.1.20):", "Thêm IP",
                JOptionPane.PLAIN_MESSAGE);
        if (text == null) return;
        try {
            InetAddress ip = parseIp(text);
            discovery.addManual(ip);
            message.setText("Đang tìm " + ip.getHostAddress() + "…");
        } catch (IOException e) {
            error(e.getMessage());
        }
    }

    /** Chạy work ở luồng nền rồi gọi then trên luồng giao diện; lỗi thì hiện hộp thoại. */
    private <T> void task(Callable<T> work, Consumer<T> then) {
        new SwingWorker<T, Void>() {
            @Override
            protected T doInBackground() throws Exception {
                return work.call();
            }

            @Override
            protected void done() {
                try {
                    then.accept(get());
                } catch (ExecutionException e) {
                    message.setText(" ");
                    error(e.getCause().getMessage());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }.execute();
    }

    // ---- Hiển thị ----

    private NetFile selectedFile() {
        int row = fileTable.getSelectedRow();
        return row < 0 ? null : shownFiles.get(fileTable.convertRowIndexToModel(row));
    }

    private Download selectedDownload() {
        int row = downloadTable.getSelectedRow();
        return row < 0 ? null : downloads.get(row);
    }

    private void updateButtons() {
        NetFile f = selectedFile();
        // Hai cặp nút này không bao giờ dùng cùng lúc, nên chỉ hiện một nút của mỗi cặp.
        boolean local = f != null && f.local();
        get.setVisible(!local);
        get.setEnabled(f != null);
        unshare.setVisible(local);
        Download d = selectedDownload();
        State state = d == null ? null : d.status().state();
        pause.setVisible(state == State.RUNNING || state == State.WAITING);
        resume.setVisible(state == State.PAUSED || state == State.FAILED);
        cancel.setVisible(state != null);
        cancel.setText(state == State.DONE ? "Bỏ khỏi danh sách" : "Hủy tải");
    }

    /** Cột bên trái: máy này ở trên, các máy khác ở dưới. */
    private JComponent sidebar(String machine, int port) {
        JButton addIp = new Theme.Button("Thêm IP…", Theme.Kind.ON_DARK);
        addIp.addActionListener(e -> askIp());
        JPanel top = new JPanel(new GridLayout(0, 1));
        top.setOpaque(false);
        top.add(Theme.label("Máy này", Font.PLAIN, 12f, Theme.ON_INK_MUTED));
        top.add(Theme.label(machine, Font.BOLD, 17f, Color.WHITE));
        top.add(Theme.label("cổng " + port, Font.PLAIN, 12f, Theme.ON_INK_MUTED));
        top.add(new JLabel(" "));
        top.add(Theme.label("Máy đang online", Font.BOLD, 14f, Color.WHITE));
        JScrollPane peers = new JScrollPane(peerList, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        peers.setBorder(BorderFactory.createEmptyBorder());
        peers.setOpaque(false);
        peers.getViewport().setOpaque(false);
        JPanel side = new JPanel(new BorderLayout(0, 10));
        side.setBackground(Theme.INK);
        side.setBorder(BorderFactory.createEmptyBorder(16, 20, 18, 16));
        side.setPreferredSize(new Dimension(230, 0));
        side.add(top, BorderLayout.NORTH);
        side.add(peers, BorderLayout.CENTER);
        side.add(addIp, BorderLayout.SOUTH);
        return side;
    }

    private void showPeers() {
        List<Peer> peers = new ArrayList<>(discovery.peers());
        peers.sort(Comparator.comparing(Peer::name).thenComparing(p -> p.address().toString()));
        if (peers.equals(shownPeers)) return;
        shownPeers = peers;
        peerList.show(peers);
    }

    private void showDownloads() {
        for (int i = 0; i < downloads.size(); i++) {
            Object[] cells = cells(downloads.get(i).status());
            boolean justDone = cells[3].toString().startsWith("Xong") && !cells[3].equals(downloadModel.getValueAt(i, 3));
            for (int c = 0; c < cells.length; c++) {
                if (!cells[c].equals(downloadModel.getValueAt(i, c))) downloadModel.setValueAt(cells[c], i, c);
            }
            if (justDone) background.execute(this::refreshFiles);
        }
        Download shown = selectedDownload();
        if (shown == null && !downloads.isEmpty()) shown = downloads.getLast(); // chưa chọn thì hiện lượt mới nhất
        if (shown == null) pieceMap.show(new String[0], Map.of());
        else pieceMap.show(shown.pieceSources(), shown.status().bytesBySource());
        updateButtons();
    }

    /** Hỏi LIST mọi máy cùng lúc, để một máy treo không làm chậm các máy khác. Chạy ở luồng nền. */
    private void refreshFiles() {
        try {
            List<Callable<List<FileInfo>>> jobs = new ArrayList<>();
            for (Peer p : discovery.peers()) {
                jobs.add(() -> {
                    try (PeerClient c = new PeerClient(p.address())) {
                        return c.list();
                    }
                });
            }
            List<List<FileInfo>> remote = new ArrayList<>();
            try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
                for (Future<List<FileInfo>> f : pool.invokeAll(jobs, 8, TimeUnit.SECONDS)) {
                    if (f.state() == Future.State.SUCCESS) remote.add(f.resultNow());
                }
            }
            List<NetFile> files = merge(store.list(), remote);
            SwingUtilities.invokeLater(() -> showFiles(files));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            e.printStackTrace(); // ném ra ngoài thì lịch chạy mỗi 5 giây sẽ dừng hẳn
        }
    }

    private void showFiles(List<NetFile> files) {
        if (files.equals(shownFiles)) return;
        NetFile selected = selectedFile();
        shownFiles = List.of(); // xóa dòng sẽ gọi updateButtons, khi đó không được tra danh sách cũ
        fileModel.setRowCount(0);
        shownFiles = files;
        for (NetFile f : files) fileModel.addRow(new Object[] {f.name(), f.size(), f.sources(), f.local()});
        for (int i = 0; selected != null && i < files.size(); i++) {
            int row = files.get(i).id().equals(selected.id()) ? fileTable.convertRowIndexToView(i) : -1;
            if (row >= 0) fileTable.setRowSelectionInterval(row, row);
        }
    }

    static List<NetFile> merge(List<FileInfo> local, Collection<List<FileInfo>> remote) {
        Map<String, NetFile> byId = new LinkedHashMap<>();
        for (FileInfo f : local) byId.put(f.id(), new NetFile(f.id(), f.name(), f.size(), 0, true));
        for (List<FileInfo> peer : remote) {
            for (FileInfo f : peer) {
                byId.merge(f.id(), new NetFile(f.id(), f.name(), f.size(), 1, false),
                        (a, b) -> new NetFile(a.id, a.name, a.size, a.sources + 1, a.local));
            }
        }
        return byId.values().stream().sorted(Comparator.comparing(NetFile::name).thenComparing(NetFile::id)).toList();
    }

    static Object[] cells(Status s) {
        int percent = s.size() == 0 ? (s.state() == State.DONE ? 100 : 0) : (int) (s.done() * 100 / s.size());
        String state = switch (s.state()) {
            case RUNNING -> "Đang tải";
            case WAITING -> percent == 100 ? "Đang hoàn tất" : "Đang chờ nguồn";
            case PAUSED -> "Tạm dừng";
            case DONE -> String.format("Xong (%.1f giây)", s.seconds());
            case FAILED -> "Lỗi: " + s.error();
        };
        String speed = s.state() == State.RUNNING || s.state() == State.DONE ? sizeText((long) s.speed()) + "/s" : "";
        return new Object[] {s.name(), percent, speed, state};
    }

    /** Chỉ nhận IPv4 dạng số, để không phải hỏi DNS trên luồng giao diện. */
    static InetAddress parseIp(String text) throws IOException {
        String ip = text.strip();
        if (!IPV4.matcher(ip).matches()) throw new IOException("Địa chỉ IP không hợp lệ: " + ip);
        return InetAddress.getByName(ip);
    }

    static String sizeText(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double v = bytes;
        int unit = -1;
        while (v >= 1024 && unit < 2) {
            v /= 1024;
            unit++;
        }
        return String.format("%.1f %s", v, new String[] {"KB", "MB", "GB"}[unit]);
    }

    private void error(String text) {
        JOptionPane.showMessageDialog(this, text, "LanShare", JOptionPane.ERROR_MESSAGE);
    }

    private static DefaultTableModel model(String[] columns, Class<?>... types) {
        return new DefaultTableModel(columns, 0) {
            @Override public Class<?> getColumnClass(int c) { return types[c]; }
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
    }
}

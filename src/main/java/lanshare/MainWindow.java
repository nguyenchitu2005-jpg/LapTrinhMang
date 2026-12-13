package lanshare;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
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
import java.util.stream.Collectors;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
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
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableCellRenderer;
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

    private final DefaultTableModel peerModel = model(new String[] {"Tên máy", "Địa chỉ"}, String.class, String.class);
    private final DefaultTableModel fileModel = model(new String[] {"Tên tệp", "Kích thước", "Số máy khác có", "Máy này có"},
            String.class, Long.class, Integer.class, Boolean.class);
    private final DefaultTableModel downloadModel = model(
            new String[] {"Tên tệp", "Tiến độ", "Tốc độ", "Trạng thái", "Đã nhận từ từng máy"},
            String.class, Integer.class, String.class, String.class, String.class);
    private final JTable fileTable = new JTable(fileModel);
    private final JTable downloadTable = new JTable(downloadModel) {
        @Override
        public String getToolTipText(MouseEvent e) { // cột hẹp thường cắt mất lỗi và danh sách nguồn
            int row = rowAtPoint(e.getPoint());
            int column = columnAtPoint(e.getPoint());
            return row < 0 || column < 0 ? null : String.valueOf(getValueAt(row, column));
        }
    };

    private final JButton get = new JButton("Tải");
    private final JButton unshare = new JButton("Ngừng chia sẻ");
    private final JButton pause = new JButton("Tạm dừng");
    private final JButton resume = new JButton("Tiếp tục");
    private final JButton cancel = new JButton("Hủy tải");
    private final PieceMap pieceMap = new PieceMap();
    private final JLabel message = new JLabel(" ");

    private List<Peer> shownPeers = List.of();
    private List<NetFile> shownFiles = List.of();
    private final List<Download> downloads = new ArrayList<>(); // cùng thứ tự với downloadModel

    public MainWindow(String title, Store store, Discovery discovery) {
        super(title);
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
                if (e.getClickCount() == 2) get.doClick();
            }
        });
        downloadTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        downloadTable.getColumnModel().getColumn(1).setCellRenderer(new ProgressRenderer());
        int[] widths = {180, 120, 80, 150, 520};
        for (int i = 0; i < widths.length; i++) downloadTable.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        fileTable.getColumnModel().getColumn(0).setPreferredWidth(280);

        JSplitPane top = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                titled("Máy đang online", new JTable(peerModel), null), titled("Tệp trong mạng", fileTable, null));
        top.setDividerLocation(280);
        JPanel downloadFooter = new JPanel(new BorderLayout());
        downloadFooter.add(pieceMap, BorderLayout.CENTER);
        downloadFooter.add(row(pause, resume, cancel), BorderLayout.SOUTH);
        JSplitPane all = new JSplitPane(JSplitPane.VERTICAL_SPLIT, top,
                titled("Lượt tải", downloadTable, downloadFooter));
        all.setDividerLocation(260);
        all.setResizeWeight(0.5);

        message.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        add(toolbar(sorter), BorderLayout.NORTH);
        add(all, BorderLayout.CENTER);
        add(message, BorderLayout.SOUTH);
        setSize(1100, 620);
        setLocationRelativeTo(null);
        setDefaultCloseOperation(EXIT_ON_CLOSE);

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

    private JComponent toolbar(TableRowSorter<DefaultTableModel> sorter) {
        JButton share = new JButton("Chia sẻ tệp…");
        share.addActionListener(e -> chooseAndShare());
        JButton addIp = new JButton("Thêm IP…");
        addIp.addActionListener(e -> askIp());

        JTextField filter = new JTextField(18);
        JLabel filterLabel = new JLabel("Lọc tên tệp:");
        filterLabel.setLabelFor(filter);
        filter.getDocument().addDocumentListener(new DocumentListener() {
            private void apply() {
                sorter.setRowFilter(RowFilter.regexFilter("(?iu)" + Pattern.quote(filter.getText().strip()), 0));
            }

            @Override public void insertUpdate(DocumentEvent e) { apply(); }
            @Override public void removeUpdate(DocumentEvent e) { apply(); }
            @Override public void changedUpdate(DocumentEvent e) { apply(); }
        });
        return row(share, unshare, get, addIp, filterLabel, filter);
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
        get.setEnabled(f != null && !f.local());
        unshare.setEnabled(f != null && f.local());
        Download d = selectedDownload();
        State state = d == null ? null : d.status().state();
        pause.setEnabled(state == State.RUNNING || state == State.WAITING);
        resume.setEnabled(state == State.PAUSED || state == State.FAILED);
        cancel.setEnabled(state != null);
        cancel.setText(state == State.DONE ? "Bỏ khỏi danh sách" : "Hủy tải");
    }

    private void showPeers() {
        List<Peer> peers = new ArrayList<>(discovery.peers());
        peers.sort(Comparator.comparing(Peer::name).thenComparing(p -> p.address().toString()));
        if (peers.equals(shownPeers)) return; // không vẽ lại để giữ dòng đang chọn
        shownPeers = peers;
        peerModel.setRowCount(0);
        for (Peer p : peers) {
            peerModel.addRow(new Object[] {p.name(), p.address().getAddress().getHostAddress() + ":" + p.address().getPort()});
        }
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
        pieceMap.show(shown, shown == null ? new String[0] : shown.pieceSources());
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
        String sources = s.bytesBySource().entrySet().stream().map(e -> e.getKey() + " " + sizeText(e.getValue()))
                .collect(Collectors.joining(", "));
        return new Object[] {s.name(), percent, speed, state, sources};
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

    private static final class ProgressRenderer extends JProgressBar implements TableCellRenderer {
        ProgressRenderer() {
            super(0, 100);
            setStringPainted(true);
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus,
                                                       int row, int column) {
            setValue((Integer) value);
            return this;
        }
    }

    private static JPanel row(Component... items) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT));
        for (Component c : items) p.add(c);
        return p;
    }

    private static JComponent titled(String title, JTable table, JComponent footer) {
        JPanel p = new JPanel(new BorderLayout());
        p.setBorder(BorderFactory.createTitledBorder(title));
        p.add(new JScrollPane(table), BorderLayout.CENTER);
        if (footer != null) p.add(footer, BorderLayout.SOUTH);
        return p;
    }

    private static DefaultTableModel model(String[] columns, Class<?>... types) {
        return new DefaultTableModel(columns, 0) {
            @Override public Class<?> getColumnClass(int c) { return types[c]; }
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
    }
}

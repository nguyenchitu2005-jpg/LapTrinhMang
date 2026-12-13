package lanshare;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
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
import javax.swing.RowFilter;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import lanshare.Protocol.FileInfo;

/** Cửa sổ chính. Việc mạng và băm tệp chạy ở luồng khác; ở đây chỉ vẽ. */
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
    private final JLabel status = new JLabel(" ");
    private List<Peer> shownPeers = List.of();
    private List<NetFile> shownFiles = List.of();

    public MainWindow(String title, Store store, Discovery discovery) {
        super(title);
        this.store = store;
        this.discovery = discovery;

        JTable files = new JTable(fileModel);
        files.setDefaultRenderer(Long.class, new DefaultTableCellRenderer() {
            @Override
            protected void setValue(Object value) {
                setHorizontalAlignment(RIGHT);
                setText(value == null ? "" : sizeText((Long) value));
            }
        });
        TableRowSorter<DefaultTableModel> sorter = new TableRowSorter<>(fileModel);
        files.setRowSorter(sorter);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                titled("Máy đang online", new JTable(peerModel)), titled("Tệp trong mạng", files));
        split.setDividerLocation(280);

        status.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        add(toolbar(sorter), BorderLayout.NORTH);
        add(split, BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
        setSize(900, 500);
        setLocationRelativeTo(null);
        setDefaultCloseOperation(EXIT_ON_CLOSE);

        new Timer(500, e -> showPeers()).start();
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

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT));
        bar.add(share);
        bar.add(addIp);
        bar.add(filterLabel);
        bar.add(filter);
        return bar;
    }

    private void chooseAndShare() {
        JFileChooser chooser = new JFileChooser();
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path file = chooser.getSelectedFile().toPath();
        status.setText("Đang băm " + file.getFileName() + "…");
        new SwingWorker<Manifest, Void>() {
            @Override
            protected Manifest doInBackground() throws IOException {
                return store.share(file);
            }

            @Override
            protected void done() {
                try {
                    status.setText("Đang chia sẻ " + get().name());
                    background.execute(MainWindow.this::refreshFiles);
                } catch (ExecutionException e) {
                    status.setText(" ");
                    error("Không chia sẻ được tệp:\n" + e.getCause().getMessage());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }.execute();
    }

    private void askIp() {
        String text = JOptionPane.showInputDialog(this, "Địa chỉ IP của máy kia (ví dụ 192.168.1.20):", "Thêm IP",
                JOptionPane.PLAIN_MESSAGE);
        if (text == null) return;
        try {
            InetAddress ip = parseIp(text);
            discovery.addManual(ip);
            status.setText("Đang tìm " + ip.getHostAddress() + "…");
        } catch (IOException e) {
            error(e.getMessage());
        }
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
        shownFiles = files;
        fileModel.setRowCount(0);
        for (NetFile f : files) fileModel.addRow(new Object[] {f.name(), f.size(), f.sources(), f.local()});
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

    private void error(String message) {
        JOptionPane.showMessageDialog(this, message, "LanShare", JOptionPane.ERROR_MESSAGE);
    }

    private static JComponent titled(String title, JTable table) {
        JScrollPane pane = new JScrollPane(table);
        pane.setBorder(BorderFactory.createTitledBorder(title));
        return pane;
    }

    private static DefaultTableModel model(String[] columns, Class<?>... types) {
        return new DefaultTableModel(columns, 0) {
            @Override public Class<?> getColumnClass(int c) { return types[c]; }
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
    }
}

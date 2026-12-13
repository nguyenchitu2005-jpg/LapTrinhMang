package lanshare;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lanshare.Protocol.FileInfo;

/** Các tệp đang chia sẻ và đang tải dở trên máy này. Gọi được từ nhiều luồng. */
public final class Store implements Closeable {
    /** Thứ tự khóa: Store trước, Entry sau. Không gọi drop() khi đang giữ khóa Entry. */
    private static final class Entry {
        final Manifest manifest;
        final BitSet have = new BitSet();
        RandomAccessFile part; // khác null khi đang tải dở
        Path path;             // khác null khi đã đủ mảnh
        long mtime;

        Entry(Manifest manifest) { this.manifest = manifest; }
    }

    private final Path dataDir;
    private final Path metaDir;
    private final FileChannel lock;
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    /**
     * Nạp lại tệp chia sẻ và tệp tải dở của lần chạy trước.
     * shortcut: băm lại .part ngay tại đây nên mở chương trình chậm khi tệp dở rất lớn; chuyển sang chạy nền nếu cần.
     */
    public Store(Path dataDir) throws IOException {
        this.dataDir = dataDir.toAbsolutePath().normalize();
        this.metaDir = Files.createDirectories(this.dataDir.resolve("meta"));
        this.lock = lock(metaDir.resolve("lock"));
        try (DirectoryStream<Path> metas = Files.newDirectoryStream(metaDir, "*.meta")) {
            for (Path meta : metas) {
                try {
                    load(meta);
                } catch (IOException | InvalidPathException e) {
                    System.err.println("Bỏ qua " + meta + ": " + e);
                }
            }
        }
    }

    /** Băm rồi chia sẻ tệp tại chỗ, không chép. Chạy lâu với tệp lớn. */
    public Manifest share(Path file) throws IOException {
        Path path = file.toAbsolutePath().normalize();
        if (!Files.isRegularFile(path)) throw new IOException("Không phải tệp: " + path);
        long mtime = mtime(path);
        Manifest m = Manifest.of(path);
        if (!unchanged(path, mtime, m.size())) throw new IOException("Tệp bị thay đổi trong lúc băm: " + path);
        synchronized (this) {
            Entry old = live(m.id());
            if (old != null) {
                if (old.part != null) throw new IOException("Tệp này đang được tải về, hãy hủy lượt tải trước");
                return old.manifest;
            }
            Files.deleteIfExists(partFile(m.id())); // còn sót thì lần mở sau sẽ bị hiểu nhầm là đang tải dở
            writeMeta(m, path, mtime);
            entries.put(m.id(), complete(m, path, mtime));
        }
        return m;
    }

    /** Chỉ gồm tệp đã đủ mảnh. */
    public List<FileInfo> list() {
        List<FileInfo> files = new ArrayList<>();
        for (String id : entries.keySet()) {
            Entry e = live(id);
            if (e == null) continue;
            synchronized (e) {
                if (e.path != null) files.add(new FileInfo(id, e.manifest.name(), e.manifest.size()));
            }
        }
        return files;
    }

    /** null nếu không có. */
    public Manifest manifest(String id) {
        Entry e = live(id);
        return e == null ? null : e.manifest;
    }

    /** Bản sao bitmap các mảnh đang có; null nếu không có tệp. */
    public BitSet have(String id) {
        Entry e = live(id);
        if (e == null) return null;
        synchronized (e) {
            return (BitSet) e.have.clone();
        }
    }

    /** null nếu không có tệp, chưa có mảnh, hoặc số mảnh ngoài phạm vi. */
    public byte[] readPiece(String id, int i) throws IOException {
        Entry e = live(id);
        if (e == null || i < 0) return null;
        Path path;
        synchronized (e) {
            if (!e.have.get(i)) return null;
            if (e.part != null) return read(e.part, e.manifest, i);
            path = e.path;
        }
        if (path == null) return null; // vừa bị hủy
        try (RandomAccessFile f = new RandomAccessFile(path.toFile(), "r")) {
            return read(f, e.manifest, i);
        }
    }

    /** Chuẩn bị chỗ cho một lượt tải mới. Không làm gì nếu tệp đã đang tải dở. */
    public synchronized void begin(Manifest m) throws IOException {
        Entry old = live(m.id());
        if (old != null) {
            if (old.part == null) throw new IOException("Máy này đã có tệp " + old.manifest.name());
            return;
        }
        if (Files.getFileStore(dataDir).getUsableSpace() < m.size()) {
            throw new IOException("Không đủ dung lượng đĩa cho " + m.name());
        }
        Files.deleteIfExists(partFile(m.id()));
        writeMeta(m, null, 0);
        Entry e = new Entry(m);
        try {
            e.part = openPart(m.id());
        } catch (IOException ex) {
            Files.deleteIfExists(metaFile(m.id()));
            throw ex;
        }
        entries.put(m.id(), e);
    }

    /** Kiểm tra hash rồi ghi. false nếu dữ liệu sai; ghi lại mảnh đã có thì bỏ qua và trả về true. */
    public boolean writePiece(String id, int i, byte[] data) throws IOException {
        Entry e = entries.get(id);
        if (e == null) throw new IOException("Lượt tải đã bị hủy");
        if (!e.manifest.verify(i, data)) return false;
        synchronized (e) {
            if (e.have.get(i)) return true;
            if (e.part == null) throw new IOException("Lượt tải đã bị hủy");
            e.part.seek((long) i * Manifest.PIECE_SIZE);
            e.part.write(data);
            e.have.set(i);
        }
        return true;
    }

    /** Đổi .part thành tên thật (không ghi đè tệp có sẵn) và bắt đầu chia sẻ tệp đó. */
    public synchronized Path finish(String id) throws IOException {
        Entry e = entries.get(id);
        if (e == null) throw new IOException("Lượt tải đã bị hủy");
        RandomAccessFile file;
        synchronized (e) {
            if (e.part == null) return e.path;
            if (e.have.cardinality() != e.manifest.pieces()) throw new IOException("Tệp chưa đủ mảnh");
            file = e.part;
        }
        file.getFD().sync(); // có thể mất vài giây, nên không giữ khóa Entry để vẫn phát được mảnh
        synchronized (e) {
            Path part = partFile(id);
            e.part.close(); // Windows không cho đổi tên tệp đang mở
            try {
                long mtime = mtime(part);
                for (int n = 0; ; n++) {
                    Path target = dataDir.resolve(numbered(e.manifest.name(), n));
                    if (Files.exists(target)) continue;
                    // Ghi meta trước: nếu mất điện ở giữa, .part còn đó nên lần mở sau vẫn coi là đang tải.
                    writeMeta(e.manifest, target, mtime);
                    try {
                        Files.move(part, target);
                    } catch (FileAlreadyExistsException ex) {
                        continue;
                    }
                    e.path = target;
                    e.mtime = mtime;
                    e.part = null;
                    return target;
                }
            } catch (IOException ex) {
                e.part = new RandomAccessFile(part.toFile(), "rw"); // giữ lượt tải để gọi lại được
                throw ex;
            }
        }
    }

    /** Hủy lượt tải và xóa .part. Với tệp đã đủ mảnh thì chỉ ngừng chia sẻ, không xóa tệp. */
    public synchronized void cancel(String id) throws IOException {
        Entry e = entries.remove(id);
        if (e == null) return;
        synchronized (e) {
            boolean partial = e.part != null;
            if (partial) e.part.close();
            e.part = null;
            e.path = null;
            Files.deleteIfExists(metaFile(id));
            if (partial) Files.deleteIfExists(partFile(id));
        }
    }

    /** Các lượt tải dở, để tự tải tiếp khi mở lại chương trình. */
    public List<Manifest> unfinished() {
        List<Manifest> list = new ArrayList<>();
        for (Entry e : entries.values()) {
            synchronized (e) {
                if (e.part != null) list.add(e.manifest);
            }
        }
        return list;
    }

    @Override
    public synchronized void close() throws IOException {
        for (Entry e : entries.values()) {
            synchronized (e) {
                if (e.part != null) e.part.close();
            }
        }
        lock.close();
    }

    private void load(Path meta) throws IOException {
        String id = meta.getFileName().toString().replace(".meta", "");
        String path;
        long mtime;
        Manifest m;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(meta)))) {
            path = in.readUTF();
            mtime = in.readLong();
            m = Manifest.read(in, id);
        }
        if (!path.isEmpty() && !Files.exists(partFile(id))) {
            entries.put(id, complete(m, Path.of(path), mtime));
            return;
        }
        Entry e = new Entry(m);
        e.part = openPart(id);
        // Mảnh nào khớp hash thì coi là đã có; không cần tệp tiến độ riêng.
        long length = e.part.length();
        for (int i = 0; i < m.pieces(); i++) {
            if ((long) i * Manifest.PIECE_SIZE + m.pieceLength(i) > length) break;
            if (m.verify(i, read(e.part, m, i))) e.have.set(i);
        }
        entries.put(id, e);
    }

    /** Trả về null và ngừng chia sẻ nếu tệp gốc đã bị sửa hoặc xóa. */
    private Entry live(String id) {
        Entry e = entries.get(id);
        if (e == null) return null;
        synchronized (e) {
            if (e.part != null) return e;
            if (e.path != null && unchanged(e.path, e.mtime, e.manifest.size())) return e;
        }
        drop(id, e);
        return null;
    }

    private synchronized void drop(String id, Entry e) {
        if (!entries.remove(id, e)) return;
        try {
            Files.deleteIfExists(metaFile(id));
        } catch (IOException ex) {
            System.err.println("Không xóa được meta của " + id + ": " + ex); // lần mở sau sẽ kiểm tra lại
        }
    }

    private static Entry complete(Manifest m, Path path, long mtime) {
        Entry e = new Entry(m);
        e.path = path;
        e.mtime = mtime;
        e.have.set(0, m.pieces());
        return e;
    }

    private static byte[] read(RandomAccessFile f, Manifest m, int i) throws IOException {
        byte[] data = new byte[m.pieceLength(i)];
        f.seek((long) i * Manifest.PIECE_SIZE);
        f.readFully(data);
        return data;
    }

    private RandomAccessFile openPart(String id) throws IOException {
        Path part = partFile(id);
        if (!Files.exists(part)) {
            // Tệp thưa: ghi mảnh cuối trước không bắt Windows điền 0 vào toàn bộ phần phía trước.
            Files.newByteChannel(part, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE,
                    StandardOpenOption.SPARSE).close();
        }
        // Không dùng FileChannel: ngắt một luồng đang ghi sẽ đóng luôn channel của mọi luồng khác.
        return new RandomAccessFile(part.toFile(), "rw");
    }

    /** path là null khi đang tải dở. */
    private void writeMeta(Manifest m, Path path, long mtime) throws IOException {
        Path tmp = metaDir.resolve(m.id() + ".tmp");
        try (FileOutputStream file = new FileOutputStream(tmp.toFile());
                DataOutputStream out = new DataOutputStream(file)) {
            out.writeUTF(path == null ? "" : path.toString());
            out.writeLong(mtime);
            m.write(out);
            file.getFD().sync();
        }
        Files.move(tmp, metaFile(m.id()), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private Path metaFile(String id) { return metaDir.resolve(id + ".meta"); }

    private Path partFile(String id) { return metaDir.resolve(id + ".part"); }

    private static String numbered(String name, int n) {
        if (n == 0) return name;
        int dot = name.lastIndexOf('.');
        if (dot <= 0) return name + " (" + n + ")";
        return name.substring(0, dot) + " (" + n + ")" + name.substring(dot);
    }

    private static long mtime(Path p) throws IOException {
        return Files.getLastModifiedTime(p).toMillis();
    }

    private static boolean unchanged(Path p, long mtime, long size) {
        try {
            return Files.size(p) == size && mtime(p) == mtime;
        } catch (IOException e) {
            return false;
        }
    }

    /** Hai chương trình cùng ghi một thư mục sẽ phá dữ liệu của nhau. */
    private static FileChannel lock(Path file) throws IOException {
        FileChannel ch = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            if (ch.tryLock() != null) return ch;
        } catch (OverlappingFileLockException e) {
            // cùng một tiến trình đã mở thư mục này: báo lỗi như bên dưới
        }
        ch.close();
        throw new IOException("Thư mục đang được một cửa sổ LanShare khác dùng: " + file.getParent().getParent());
    }
}

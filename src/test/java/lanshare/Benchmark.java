package lanshare;

import java.io.IOException;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import lanshare.Download.State;
import lanshare.Download.Status;

/**
 * Đo tốc độ và khả năng phục hồi với nhiều nguồn trên cùng một máy (loopback). Kết quả in ra dạng CSV.
 * Chạy: java -cp target/classes;target/test-classes lanshare.Benchmark [cỡ tệp MB] [số lần]
 */
final class Benchmark {
    private final Path dir;
    private final Path file;
    private final Manifest m;
    private final PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
    private int nextDir;

    private record Result(double seconds, double longestStall, double lostPieceSeconds) {}

    private Benchmark(Path dir, int megabytes) throws IOException {
        this.dir = dir;
        this.file = dir.resolve("data.bin");
        Random random = new Random(1);
        byte[] piece = new byte[Manifest.PIECE_SIZE];
        try (var o = Files.newOutputStream(file)) {
            for (int i = 0; i < megabytes; i++) {
                random.nextBytes(piece);
                o.write(piece);
            }
        }
        this.m = Manifest.of(file);
    }

    public static void main(String[] args) throws Exception {
        int megabytes = args.length > 0 ? Integer.parseInt(args[0]) : 100;
        int rounds = args.length > 1 ? Integer.parseInt(args[1]) : 5;
        Path dir = Files.createTempDirectory("lanshare-bench");
        try {
            Benchmark b = new Benchmark(dir, megabytes);
            b.out.println("kich_ban,gioi_han_KBps,so_nguon,lan,giay,MBps,gian_doan_dai_nhat_giay,tai_lai_manh_mat_giay");
            for (int limit : new int[] {5000, 0}) {
                for (int sources = 1; sources <= 3; sources++) {
                    for (int r = 1; r <= rounds; r++) b.print("binh_thuong", limit, sources, r, b.run(limit, sources, null));
                }
            }
            for (int r = 1; r <= rounds; r++) b.print("nguon_dong_ket_noi", 5000, 3, r, b.run(5000, 2, true));
            for (int r = 1; r <= rounds; r++) b.print("nguon_im_lang", 5000, 3, r, b.run(5000, 2, false));
        } finally {
            try (var files = Files.walk(dir)) {
                for (Path p : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private void print(String name, int limit, int sources, int round, Result r) {
        double mb = m.size() / 1048576.0;
        out.printf(java.util.Locale.ROOT, "%s,%d,%d,%d,%.3f,%.1f,%.3f,%.3f%n", name, limit, sources, round, r.seconds,
                mb / r.seconds, r.longestStall, r.lostPieceSeconds);
    }

    /** broken: null là không có sự cố; true/false là thêm một nguồn giả sẽ đóng kết nối / im lặng giữa mảnh đầu tiên. */
    private Result run(int limit, int good, Boolean broken) throws Exception {
        System.setProperty("lanshare.uploadKBps", "" + limit);
        List<AutoCloseable> open = new ArrayList<>();
        List<Peer> online = new CopyOnWriteArrayList<>();
        try {
            for (int i = 0; i < good; i++) {
                Store s = new Store(dir.resolve("s" + nextDir++));
                open.add(s);
                s.share(file);
                PeerServer server = new PeerServer(s);
                open.add(server);
                online.add(new Peer(UUID.randomUUID(), "nguon" + i,
                        new InetSocketAddress(InetAddress.getLoopbackAddress(), server.port())));
            }
            SilentSource silent = null;
            if (broken != null) {
                silent = new SilentSource(m, broken);
                open.add(silent);
                online.add(silent.peer());
            }
            Path targetDir = dir.resolve("t" + nextDir++);
            Store target = new Store(targetDir);
            open.add(target);
            Download d = new Download(m, target, () -> online);
            d.start();
            long lastProgress = System.nanoTime(), lastDone = 0;
            double stall = 0, lostPiece = 0;
            while (true) {
                Status s = d.status();
                long now = System.nanoTime();
                if (s.done() != lastDone) {
                    stall = Math.max(stall, (now - lastProgress) / 1e9);
                    lastDone = s.done();
                    lastProgress = now;
                }
                if (silent != null && lostPiece == 0 && silent.lost.isDone()) {
                    long[] lost = silent.lost.join();
                    if (target.have(m.id()).get((int) lost[0])) lostPiece = (now - lost[1]) / 1e9;
                }
                if (s.state() == State.FAILED) throw new IOException(s.error());
                if (s.state() == State.DONE) {
                    if (!Manifest.of(targetDir.resolve("data.bin")).id().equals(m.id())) throw new IOException("Sai hash");
                    Files.delete(targetDir.resolve("data.bin"));
                    return new Result(s.seconds(), stall, lostPiece);
                }
                Thread.sleep(2);
            }
        } finally {
            for (AutoCloseable c : open.reversed()) c.close();
        }
    }
}

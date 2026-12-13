package lanshare;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Tải một tệp từ nhiều nguồn cùng lúc và tự phục hồi khi nguồn mất kết nối.
 * Mọi trạng thái được bảo vệ bởi khóa của đối tượng này; không giữ khóa khi chờ mạng.
 */
public final class Download {
    public enum State { RUNNING, WAITING, PAUSED, DONE, FAILED }

    /** speed là byte/giây: 5 giây gần nhất khi đang tải, trung bình cả lượt khi đã xong. */
    public record Status(String name, long size, long done, State state, Map<String, Long> bytesBySource,
                         String error, double speed, double seconds) {}

    /** Nguồn của mảnh đã có trên đĩa trước khi mở chương trình. */
    static final String BEFORE = "";

    private static final long SUPERVISE_MS = 2_000;
    private static final long ASK_HAVE_NS = TimeUnit.SECONDS.toNanos(5);
    private static final long SPEED_WINDOW_NS = TimeUnit.SECONDS.toNanos(5);
    private static final int MAX_BACKOFF_SECONDS = 30;
    private static final int MAX_BAD_PIECES = 3;

    private final Manifest m;
    private final Store store;
    private final Supplier<Collection<Peer>> peers;

    private BitSet done = new BitSet();
    private State state = State.PAUSED;
    private String error;
    private Run run; // null khi không chạy
    private final Map<String, Long> bytesBySource = new TreeMap<>();
    private final String[] pieceSources;
    private final Deque<long[]> recent = new ArrayDeque<>(); // {thời điểm, số byte} của các mảnh vừa xong
    private long startedAt;
    private long runBytes;
    private double seconds;

    public Download(Manifest m, Store store, Supplier<Collection<Peer>> peers) {
        this.m = m;
        this.store = store;
        this.peers = peers;
        this.pieceSources = new String[m.pieces()];
    }

    /** Hỏi lần lượt các máy để lấy manifest; báo lỗi nếu không máy nào có. */
    public static Manifest findManifest(String id, Collection<Peer> peers) throws IOException {
        for (Peer p : peers) {
            try (PeerClient c = new PeerClient(p.address())) {
                Manifest m = c.manifest(id);
                if (m != null) return m;
            } catch (IOException e) {
                // máy này hỏng thì hỏi máy khác
            }
        }
        throw new IOException("Không còn máy nào có tệp này");
    }

    public String id() { return m.id(); }

    /** Bắt đầu, hoặc tiếp tục sau khi tạm dừng hay gặp lỗi. Có ghi đĩa, không gọi trên luồng giao diện. */
    public void start() throws IOException {
        synchronized (this) {
            if (run != null || state == State.DONE) return;
        }
        // Ngoài khóa: Store có thể đang bận ghi đĩa, trong khi giao diện gọi status() liên tục.
        store.begin(m);
        BitSet have = store.have(m.id());
        if (have == null) throw new IOException("Lượt tải đã bị hủy");
        synchronized (this) {
            if (run == null && state != State.DONE) launch(have);
        }
    }

    private void launch(BitSet have) {
        done = have;
        error = null;
        recent.clear();
        runBytes = 0;
        startedAt = System.nanoTime();
        run = new Run();
        Thread.ofPlatform().daemon().name("download").start(run::supervise);
    }

    public synchronized void pause() {
        if (run != null) run.end(State.PAUSED, null);
    }

    /** Hủy và xóa phần đã tải. Tệp đã tải xong thì được giữ nguyên. */
    public void cancel() throws IOException {
        synchronized (this) {
            if (state == State.DONE) return;
            pause();
        }
        store.cancel(m.id());
    }

    public synchronized Status status() {
        long now = System.nanoTime();
        while (!recent.isEmpty() && now - recent.peek()[0] > SPEED_WINDOW_NS) recent.poll();
        double elapsed = run == null ? seconds : (now - startedAt) / 1e9;
        double speed = 0;
        if (state == State.DONE) {
            speed = runBytes / Math.max(seconds, 1e-3);
        } else if (run != null) {
            double window = Math.max(Math.min(elapsed, SPEED_WINDOW_NS / 1e9), 0.5);
            speed = recent.stream().mapToLong(r -> r[1]).sum() / window;
        }
        State shown = run == null ? state : run.busy() || !recent.isEmpty() && now - recent.peekLast()[0] < 1_000_000_000L
                ? State.RUNNING : State.WAITING;
        return new Status(m.name(), m.size(), bytes(done), shown, new TreeMap<>(bytesBySource), error, speed, elapsed);
    }

    /** Máy đã gửi từng mảnh: null nếu chưa có mảnh, BEFORE nếu có từ lần chạy trước. */
    public synchronized String[] pieceSources() {
        String[] copy = pieceSources.clone();
        for (int i = done.nextSetBit(0); i >= 0; i = done.nextSetBit(i + 1)) if (copy[i] == null) copy[i] = BEFORE;
        return copy;
    }

    private long bytes(BitSet pieces) {
        if (m.pieces() == 0) return 0;
        long full = (long) pieces.cardinality() * Manifest.PIECE_SIZE;
        int last = m.pieces() - 1;
        return pieces.get(last) ? full - Manifest.PIECE_SIZE + m.pieceLength(last) : full;
    }

    /** Những gì đã biết về một máy trong lượt chạy này. */
    private static final class Source {
        long nextTry;
        int fails;
        int bad;

        Source(long nextTry) { this.nextTry = nextTry; }
    }

    /** Một lần chạy từ start() đến khi dừng. Luồng cũ đến muộn chỉ chạm vào Run cũ của nó. */
    private final class Run {
        final List<Worker> workers = new ArrayList<>();
        final Map<UUID, Source> sources = new HashMap<>();
        final int[] inFlight = new int[m.pieces()];
        boolean stopped;

        boolean busy() {
            return workers.stream().anyMatch(w -> w.piece >= 0);
        }

        /** Vòng lặp giám sát: nguồn mới, nguồn quay lại và nguồn đứt đều được xử lý ở đây. */
        void supervise() {
            int failures = 0;
            try {
                while (true) {
                    synchronized (Download.this) {
                        if (stopped) return;
                        if (done.cardinality() < m.pieces()) {
                            hire();
                            Download.this.wait(SUPERVISE_MS);
                            continue;
                        }
                    }
                    try {
                        store.finish(m.id());
                        end(State.DONE, null);
                        return;
                    } catch (IOException e) {
                        // Trình diệt virus có thể đang giữ tệp trong chốc lát, nên thử lại vài lần.
                        if (++failures == 5) {
                            end(State.FAILED, "Không hoàn tất được tệp: " + e.getMessage());
                            return;
                        }
                        Thread.sleep(1_000);
                    }
                }
            } catch (InterruptedException e) {
                end(State.PAUSED, null);
            }
        }

        /** Mở luồng tải cho mọi máy đang online mà chưa có luồng. */
        private void hire() {
            long now = System.nanoTime();
            Collection<Peer> online = peers.get();
            Set<UUID> ids = online.stream().map(Peer::id).collect(Collectors.toSet());
            sources.forEach((id, s) -> {
                if (!ids.contains(id)) { // đã offline: khi quay lại thì thử ngay, không đợi hết thời gian phạt
                    s.fails = 0;
                    s.nextTry = now;
                }
            });
            for (Peer p : online) {
                Source s = sources.computeIfAbsent(p.id(), id -> new Source(now));
                if (s.bad >= MAX_BAD_PIECES || now - s.nextTry < 0) continue;
                // So cả địa chỉ: máy vừa mở lại có peerId mới trong khi peerId cũ chưa hết hạn.
                if (workers.stream().anyMatch(w -> w.peer.id().equals(p.id()) || w.peer.address().equals(p.address()))) {
                    continue;
                }
                Worker w = new Worker(p, s);
                workers.add(w);
                Thread.ofPlatform().daemon().name("source-" + p.name()).start(w::run);
            }
        }

        /** DONE được ghi nhận cả khi vừa bấm tạm dừng, vì tệp trên đĩa đã hoàn tất. */
        void end(State newState, String message) {
            synchronized (Download.this) {
                if (stopped && newState != State.DONE) return;
                stopped = true;
                if (run == this || run == null) {
                    if (run == this) seconds = (System.nanoTime() - startedAt) / 1e9;
                    run = null;
                    state = newState;
                    error = message;
                }
                for (Worker w : workers) w.disconnect();
                Download.this.notifyAll();
            }
        }

        /**
         * Chọn mảnh cho một nguồn: hiếm nhất trước, bằng nhau thì ngẫu nhiên. Khi mọi mảnh còn thiếu đều đang được tải
         * thì cho tải trùng (tối đa 2 nơi) để một nguồn chậm không giữ chân cả tệp. Trả về -1 nếu không có việc.
         */
        private int pick(BitSet theirs) {
            ThreadLocalRandom random = ThreadLocalRandom.current();
            int best = -1, bestCount = Integer.MAX_VALUE, ties = 0;
            int spare = -1, spares = 0;
            boolean anyFree = false;
            for (int i = done.nextClearBit(0); i < m.pieces(); i = done.nextClearBit(i + 1)) {
                if (inFlight[i] == 0) anyFree = true;
                if (!theirs.get(i)) continue;
                if (inFlight[i] == 0) {
                    int count = 0;
                    for (Worker w : workers) if (w.theirs.get(i)) count++;
                    if (count < bestCount) {
                        bestCount = count;
                        ties = 0;
                    }
                    if (count == bestCount && random.nextInt(++ties) == 0) best = i;
                } else if (inFlight[i] == 1 && random.nextInt(++spares) == 0) {
                    spare = i;
                }
            }
            return anyFree ? best : spare;
        }

        /** Một nguồn, một kết nối, một luồng. Nguồn nhanh quay vòng nhanh nên tự nhận nhiều mảnh hơn. */
        private final class Worker {
            final Peer peer;
            final Source source;
            PeerClient client;
            BitSet theirs = new BitSet();
            int piece = -1;

            Worker(Peer peer, Source source) {
                this.peer = peer;
                this.source = source;
            }

            void run() {
                try (PeerClient c = new PeerClient(peer.address())) {
                    synchronized (Download.this) {
                        if (stopped) return;
                        client = c;
                    }
                    work(c);
                } catch (IOException e) {
                    retryAfterFailure();
                } catch (InterruptedException e) {
                    // không ai ngắt luồng này; nếu có thì dừng
                } finally {
                    synchronized (Download.this) {
                        workers.remove(this);
                        Download.this.notifyAll(); // để mảnh vừa trả lại có người nhận ngay
                    }
                }
            }

            private void work(PeerClient c) throws IOException, InterruptedException {
                long askedAt = System.nanoTime() - ASK_HAVE_NS;
                while (true) {
                    if (System.nanoTime() - askedAt >= ASK_HAVE_NS) {
                        BitSet have = c.have(m);
                        askedAt = System.nanoTime();
                        synchronized (Download.this) {
                            if (have == null) { // máy này không có tệp, lát nữa hỏi lại
                                source.nextTry = askedAt + ASK_HAVE_NS;
                                return;
                            }
                            theirs = have;
                        }
                    }
                    int i;
                    synchronized (Download.this) {
                        if (stopped || source.bad >= MAX_BAD_PIECES) return;
                        i = pick(theirs);
                        if (i < 0) {
                            Download.this.wait(1_000);
                            askedAt = System.nanoTime() - ASK_HAVE_NS; // máy kia có thể vừa tải thêm được mảnh
                            continue;
                        }
                        piece = i;
                        inFlight[i]++;
                    }
                    try {
                        receive(c, i);
                    } finally {
                        synchronized (Download.this) {
                            piece = -1;
                            inFlight[i]--;
                        }
                    }
                }
            }

            private void receive(PeerClient c, int i) throws IOException {
                byte[] data = c.get(m, i);
                if (data == null) throw new IOException("Máy kia không còn mảnh " + i);
                boolean valid;
                try {
                    valid = store.writePiece(m.id(), i, data);
                } catch (IOException e) {
                    end(State.FAILED, "Không ghi được đĩa: " + e.getMessage());
                    return;
                }
                synchronized (Download.this) {
                    if (stopped) return;
                    if (!valid) {
                        source.bad++;
                        return;
                    }
                    source.fails = 0;
                    if (done.get(i)) return; // nguồn khác đã xong trước
                    done.set(i);
                    runBytes += data.length;
                    pieceSources[i] = label(peer);
                    bytesBySource.merge(pieceSources[i], (long) data.length, Long::sum);
                    recent.add(new long[] {System.nanoTime(), data.length});
                    if (done.cardinality() == m.pieces()) Download.this.notifyAll();
                }
            }

            private void retryAfterFailure() {
                synchronized (Download.this) {
                    long delay = Math.min(MAX_BACKOFF_SECONDS, 1L << Math.min(source.fails++, 5));
                    source.nextTry = System.nanoTime() + TimeUnit.SECONDS.toNanos(delay);
                }
            }

            /** Đóng socket để lệnh đọc đang chờ thoát ra ngay. */
            void disconnect() {
                if (client == null) return;
                try {
                    client.close();
                } catch (IOException e) {
                    // đang bỏ kết nối này
                }
            }
        }
    }

    /** Thêm cổng khi khác mặc định, để phân biệt nhiều chương trình chạy trên cùng một máy. */
    private static String label(Peer p) {
        int port = p.address().getPort();
        return port == Protocol.TCP_PORT ? p.name() : p.name() + ":" + port;
    }
}

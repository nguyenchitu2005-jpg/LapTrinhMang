package lanshare;

import java.net.InetSocketAddress;
import java.util.UUID;

/** Một máy khác đang online; address là cổng TCP để kết nối tới. */
public record Peer(UUID id, String name, InetSocketAddress address) {}

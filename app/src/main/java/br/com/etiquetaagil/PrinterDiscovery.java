package br.com.etiquetaagil;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ext.SdkExtensions;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** One foreground search for printers advertising raw TCP printing over DNS-SD. */
final class PrinterDiscovery implements AutoCloseable {
    private static final String RAW_PRINT_TYPE = "_pdl-datastream._tcp";
    private static final int SEARCH_MILLIS = 8_000;
    private static final int MAX_SERVICES = 32;

    record Printer(String name, String host, int port) { }

    interface Listener {
        void onPrinterFound(Printer printer);
        void onFinished(String error);
    }

    private final NsdManager nsd;
    private final WifiManager wifi;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<NsdServiceInfo> queue = new ArrayDeque<>();
    private final Set<String> names = new HashSet<>();
    private final Set<String> endpoints = new HashSet<>();
    private final Runnable timeout = () -> finish(null);
    private WifiManager.MulticastLock multicast;
    private NsdManager.ResolveListener resolver;
    private boolean listening;
    private boolean closed;

    PrinterDiscovery(Context context, Listener listener) {
        Context app = context.getApplicationContext();
        nsd = app.getSystemService(NsdManager.class);
        wifi = app.getSystemService(WifiManager.class);
        this.listener = listener;
    }

    // The activity owns the search and calls start and close on its main thread.
    void start() {
        if (listening || closed) return;
        if (nsd == null) {
            finish("Busca na rede indisponível neste aparelho.");
            return;
        }
        try {
            acquireMulticast();
            nsd.discoverServices(RAW_PRINT_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery);
            listening = true;
            main.postDelayed(timeout, SEARCH_MILLIS);
        } catch (IllegalArgumentException | IllegalStateException | SecurityException error) {
            finish("Não foi possível iniciar a busca na rede.");
        }
    }

    private void acquireMulticast() {
        // Since T Extension 7 Android manages Wi-Fi multicast for foreground NSD.
        boolean managed = Build.VERSION.SDK_INT >= 34 || (Build.VERSION.SDK_INT == 33
                && SdkExtensions.getExtensionVersion(Build.VERSION_CODES.TIRAMISU) >= 7);
        if (!managed && wifi != null) {
            multicast = wifi.createMulticastLock("EtiquetaAgil:printer-discovery");
            multicast.acquire();
        }
    }

    private final NsdManager.DiscoveryListener discovery = new NsdManager.DiscoveryListener() {
        @Override public void onDiscoveryStarted(String type) { }

        @Override public void onServiceFound(NsdServiceInfo service) {
            main.post(() -> add(service));
        }

        @Override public void onServiceLost(NsdServiceInfo service) {
            main.post(() -> queue.removeIf(next -> next.getServiceName().equals(service.getServiceName())));
        }

        @Override public void onDiscoveryStopped(String type) {
            main.post(() -> finish(null));
        }

        @Override public void onStartDiscoveryFailed(String type, int error) {
            main.post(() -> {
                listening = false;
                finish("A busca na rede falhou. Confira a conexão e tente novamente.");
            });
        }

        @Override public void onStopDiscoveryFailed(String type, int error) { }
    };

    private void add(NsdServiceInfo service) {
        if (closed || names.size() >= MAX_SERVICES) return;
        String type = service.getServiceType();
        String name = service.getServiceName();
        if (type == null || name == null || name.isEmpty() || name.length() > 128) return;
        type = type.toLowerCase(Locale.ROOT);
        if (!type.equals(RAW_PRINT_TYPE) && !type.equals(RAW_PRINT_TYPE + ".")
                && !type.equals(RAW_PRINT_TYPE + ".local.")) return;
        if (!names.add(name)) return;
        queue.addLast(service);
        resolveNext();
    }

    @SuppressWarnings("deprecation") // Bounded discovery also supports API 26 to 33.
    private void resolveNext() {
        if (closed || resolver != null || queue.isEmpty()) return;
        NsdServiceInfo service = queue.removeFirst();
        resolver = new NsdManager.ResolveListener() {
            @Override public void onServiceResolved(NsdServiceInfo result) {
                main.post(() -> completed(this, result));
            }

            @Override public void onResolveFailed(NsdServiceInfo ignored, int error) {
                main.post(() -> completed(this, null));
            }
        };
        try {
            nsd.resolveService(service, resolver);
        } catch (IllegalArgumentException | IllegalStateException error) {
            resolver = null;
            main.post(this::resolveNext);
        } catch (SecurityException error) {
            finish("O Android bloqueou o acesso à rede local.");
        }
    }

    private void completed(NsdManager.ResolveListener source, NsdServiceInfo service) {
        if (closed || source != resolver) return;
        resolver = null;
        if (service != null && service.getPort() >= 1 && service.getPort() <= 65535) {
            String host = preferredHost(service);
            if (host != null && endpoints.add(host + "/" + service.getPort())) {
                listener.onPrinterFound(new Printer(displayName(service.getServiceName()), host, service.getPort()));
            }
        }
        resolveNext();
    }

    @SuppressWarnings("deprecation")
    private static String preferredHost(NsdServiceInfo service) {
        if (Build.VERSION.SDK_INT < 34) return localHost(service.getHost());
        List<InetAddress> hosts = service.getHostAddresses();
        String ipv6 = null;
        for (InetAddress address : hosts) {
            String host = localHost(address);
            if (host == null) continue;
            if (address instanceof Inet4Address) return host;
            ipv6 = host;
        }
        return ipv6;
    }

    private static String localHost(InetAddress address) {
        if (address instanceof Inet4Address && (address.isSiteLocalAddress() || address.isLinkLocalAddress())) {
            return address.getHostAddress();
        }
        if (address instanceof Inet6Address ipv6) {
            boolean uniqueLocal = (ipv6.getAddress()[0] & 0xFE) == 0xFC;
            if (uniqueLocal || (ipv6.isLinkLocalAddress() && ipv6.getScopeId() != 0)) {
                return ipv6.getHostAddress();
            }
        }
        return null;
    }

    private static String displayName(String name) {
        if (name == null) return "Impressora da rede";
        StringBuilder clean = new StringBuilder();
        name.codePoints()
                .filter(ch -> !Character.isISOControl(ch) && Character.getType(ch) != Character.FORMAT)
                .limit(63).forEach(clean::appendCodePoint);
        String result = clean.toString().trim();
        return result.isEmpty() ? "Impressora da rede" : result;
    }

    private void finish(String error) {
        if (closed) return;
        close();
        listener.onFinished(error);
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        main.removeCallbacks(timeout);
        queue.clear();
        if (listening) {
            listening = false;
            try {
                nsd.stopServiceDiscovery(discovery);
            } catch (IllegalArgumentException | IllegalStateException ignored) {
                // A platform callback may have already stopped discovery.
            }
        }
        if (Build.VERSION.SDK_INT >= 34 && resolver != null) {
            try {
                nsd.stopServiceResolution(resolver);
            } catch (IllegalArgumentException | IllegalStateException ignored) {
                // A resolution can complete while the dialog is closing.
            }
        }
        resolver = null;
        if (multicast != null && multicast.isHeld()) multicast.release();
        multicast = null;
    }
}

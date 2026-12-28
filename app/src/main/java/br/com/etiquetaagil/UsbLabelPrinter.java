package br.com.etiquetaagil;

import android.app.PendingIntent;
import android.content.Context;
import android.hardware.usb.UsbConfiguration;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class UsbLabelPrinter {
    private static final int PRINTER_SUBCLASS = 1;
    private static final int UNIDIRECTIONAL = 1;
    private static final int BIDIRECTIONAL = 2;
    private static final int GET_CONFIGURATION = 8;
    // Before Android 9, bulkTransfer truncates larger requests to 16 KiB.
    private static final int CHUNK_BYTES = 16_384;

    private UsbLabelPrinter() {}

    public static List<UsbDevice> supportedDevices(Context context) {
        UsbManager manager = context.getSystemService(UsbManager.class);
        List<UsbDevice> result = new ArrayList<>();
        if (manager != null) {
            for (UsbDevice device : manager.getDeviceList().values()) {
                if (supportsDevice(device)) {
                    result.add(device);
                }
            }
        }
        result.sort(Comparator.comparing(UsbDevice::getDeviceName));
        return result;
    }

    public static boolean hasPermission(Context context, UsbDevice device) {
        UsbManager manager = context.getSystemService(UsbManager.class);
        return manager != null && device != null && isAttached(manager, device) && manager.hasPermission(device);
    }

    public static void requestPermission(Context context, UsbDevice device, PendingIntent callback) {
        UsbManager manager = context.getSystemService(UsbManager.class);
        if (manager == null || !isAttached(manager, device) || !supportsDevice(device)) {
            throw new IllegalStateException("Conecte uma impressora USB compatível para continuar.");
        }
        manager.requestPermission(device, callback);
    }

    /** Sends one job to a USB printer for which the user has already granted access. */
    public static void print(Context context, UsbDevice device, Label label, ThermalPrinter.Protocol protocol,
                             int dpi, double gapMm, int copies) throws IOException {
        UsbManager manager = context.getSystemService(UsbManager.class);
        if (manager == null || !isAttached(manager, device)) {
            throw new IOException("A impressora USB foi desconectada.");
        }
        if (!manager.hasPermission(device)) {
            throw new IOException("O Android ainda não liberou o acesso à impressora USB.");
        }
        if (!supportsDevice(device)) {
            throw new IOException("A impressora não oferece uma interface USB de impressão direta compatível.");
        }
        byte[] job = ThermalPrinter.createJob(label, protocol, dpi, gapMm, copies);
        UsbDeviceConnection connection = manager.openDevice(device);
        if (connection == null) {
            throw new IOException("Não foi possível abrir a conexão USB da impressora.");
        }
        try {
            Port port = findPort(activeConfiguration(connection, device));
            if (port == null) {
                throw new IOException("A configuração USB ativa não oferece impressão direta.");
            }
            send(connection, port, job);
        } finally {
            connection.close();
        }
    }

    private static boolean isAttached(UsbManager manager, UsbDevice device) {
        if (device == null) {
            return false;
        }
        UsbDevice current = manager.getDeviceList().get(device.getDeviceName());
        return current != null && current.getDeviceId() == device.getDeviceId()
                && current.getVendorId() == device.getVendorId() && current.getProductId() == device.getProductId();
    }

    private static boolean supportsDevice(UsbDevice device) {
        for (int index = 0; index < device.getConfigurationCount(); index++) {
            if (findPort(device.getConfiguration(index)) != null) {
                return true;
            }
        }
        return false;
    }

    private static UsbConfiguration activeConfiguration(UsbDeviceConnection connection, UsbDevice device)
            throws IOException {
        if (device.getConfigurationCount() == 1) {
            return device.getConfiguration(0);
        }
        byte[] value = new byte[1];
        int received = connection.controlTransfer(UsbConstants.USB_DIR_IN | UsbConstants.USB_TYPE_STANDARD,
                GET_CONFIGURATION, 0, 0, value, value.length, 1000);
        if (received == 1) {
            for (int index = 0; index < device.getConfigurationCount(); index++) {
                UsbConfiguration configuration = device.getConfiguration(index);
                if (configuration.getId() == (value[0] & 0xff)) {
                    return configuration;
                }
            }
        }
        throw new IOException("Não foi possível identificar a configuração USB ativa da impressora.");
    }

    private static Port findPort(UsbConfiguration configuration) {
        Port alternate = null;
        for (int index = 0; index < configuration.getInterfaceCount(); index++) {
            UsbInterface usbInterface = configuration.getInterface(index);
            int protocol = usbInterface.getInterfaceProtocol();
            if (usbInterface.getInterfaceClass() != UsbConstants.USB_CLASS_PRINTER
                    || usbInterface.getInterfaceSubclass() != PRINTER_SUBCLASS
                    || (protocol != UNIDIRECTIONAL && protocol != BIDIRECTIONAL)) {
                continue;
            }
            for (int endpointIndex = 0; endpointIndex < usbInterface.getEndpointCount(); endpointIndex++) {
                UsbEndpoint endpoint = usbInterface.getEndpoint(endpointIndex);
                if (endpoint.getDirection() == UsbConstants.USB_DIR_OUT
                        && endpoint.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    boolean selectAlternate = usbInterface.getAlternateSetting() != 0
                            || hasAlternate(configuration, usbInterface.getId());
                    Port port = new Port(usbInterface, endpoint, selectAlternate);
                    if (usbInterface.getAlternateSetting() == 0) {
                        return port;
                    }
                    if (alternate == null) {
                        alternate = port;
                    }
                    break;
                }
            }
        }
        return alternate;
    }

    private static boolean hasAlternate(UsbConfiguration configuration, int interfaceId) {
        for (int index = 0; index < configuration.getInterfaceCount(); index++) {
            UsbInterface other = configuration.getInterface(index);
            if (other.getId() == interfaceId && other.getAlternateSetting() != 0) {
                return true;
            }
        }
        return false;
    }

    private static void send(UsbDeviceConnection connection, Port port, byte[] job) throws IOException {
        UsbInterface usbInterface = port.usbInterface();
        if (!connection.claimInterface(usbInterface, true)) {
            throw new IOException("A interface USB da impressora está indisponível.");
        }
        try {
            if (port.selectAlternate() && !connection.setInterface(usbInterface)) {
                throw new IOException("O Android não conseguiu selecionar a interface de impressão USB.");
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            int offset = 0;
            while (offset < job.length) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedIOException("Envio USB interrompido.");
                }
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    throw new IOException("Tempo esgotado ao enviar os dados por USB.");
                }
                int timeout = (int) Math.min(5000, Math.max(1, TimeUnit.NANOSECONDS.toMillis(remaining)));
                int chunk = Math.min(CHUNK_BYTES, job.length - offset);
                int sent = connection.bulkTransfer(port.endpoint(), job, offset, chunk, timeout);
                if (sent <= 0) {
                    throw new IOException("Envio USB interrompido. Confira a impressora e a conexão.");
                }
                offset += sent;
            }
        } finally {
            connection.releaseInterface(usbInterface);
        }
    }

    private record Port(UsbInterface usbInterface, UsbEndpoint endpoint, boolean selectAlternate) {}
}

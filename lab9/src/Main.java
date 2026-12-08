import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;

// ZIP archive creation and SHA-256 integrity verification.
class ArchiveService {
    public static void createDemoZip(Path shared) throws IOException {
        Files.createDirectories(shared);
        Path zip = shared.resolve("backup.zip");
        if (Files.exists(zip)) return;
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("document.txt"));
            out.write("Тестовий файл архіватора P2P".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        System.out.println("Створено тестовий ZIP: " + zip.toAbsolutePath());
    }

    public static String checksum(Path path) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = Files.newInputStream(path)) {
            byte[] bytes = new byte[8192];
            int length;
            while ((length = in.read(bytes)) != -1) md.update(bytes, 0, length);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    public static boolean validArchiveName(String name) {
        return name != null && name.matches("[A-Za-z0-9_-][A-Za-z0-9._-]*\\.zip")
                && !name.contains("..");
    }
}

// Each peer acts as server (accepts GET requests) and client (downloads files).
class PeerNode {
    private final Path shared;
    private final Path downloads;
    private final int port;
    private ServerSocket server;

    PeerNode(int port, Path root) throws IOException {
        this.port = port;
        shared = root.resolve("shared");
        downloads = root.resolve("downloads");
        Files.createDirectories(shared);
        Files.createDirectories(downloads);
    }

    public void start() throws IOException {
        server = new ServerSocket();
        // Localhost only: safe student demo, with two peer processes on one laptop.
        server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
        Thread listener = new Thread(() -> {
            while (!server.isClosed()) {
                try {
                    Socket client = server.accept();
                    Thread worker = new Thread(() -> serve(client));
                    worker.setDaemon(true);
                    worker.start();
                } catch (IOException e) {
                    if (!server.isClosed()) System.out.println("Мережева помилка: " + e.getMessage());
                }
            }
        });
        listener.setDaemon(true);
        listener.start();
        System.out.println("P2P вузол запущено на 127.0.0.1:" + port);
    }

    private void serve(Socket socket) {
        try (Socket client = socket;
             DataInputStream in = new DataInputStream(client.getInputStream());
             DataOutputStream out = new DataOutputStream(client.getOutputStream())) {
            client.setSoTimeout(15000);
            String name = in.readUTF();
            if (!ArchiveService.validArchiveName(name)) {
                out.writeBoolean(false);
                out.writeUTF("Некоректна назва ZIP-файлу");
                return;
            }
            Path file = shared.resolve(name);
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                out.writeBoolean(false);
                out.writeUTF("Архів не знайдено: " + name);
                return;
            }
            long size = Files.size(file);
            if (size > 50_000_000L) {
                out.writeBoolean(false);
                out.writeUTF("Для демонстрації максимум 50 MB");
                return;
            }
            String hash = ArchiveService.checksum(file);
            out.writeBoolean(true);
            out.writeLong(size);
            out.writeUTF(hash);
            try (InputStream source = Files.newInputStream(file)) {
                byte[] bytes = new byte[8192];
                int length;
                while ((length = source.read(bytes)) != -1) out.write(bytes, 0, length);
            }
            out.flush();
            System.out.println("\nПередано архів: " + name);
        } catch (Exception e) {
            System.out.println("\nПомилка передачі: " + e.getMessage());
        }
    }

    public void download(String host, int remotePort, String name) throws Exception {
        if (!ArchiveService.validArchiveName(name)) throw new IOException("Некоректна назва ZIP-файлу");
        // Localhost-only demonstration (no untrusted remote endpoints).
        if (!host.equals("127.0.0.1") && !host.equals("localhost"))
            throw new IOException("Демо підтримує тільки localhost");
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", remotePort), 10000);
            socket.setSoTimeout(15000);
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            DataInputStream in = new DataInputStream(socket.getInputStream());
            out.writeUTF(name);
            out.flush();
            if (!in.readBoolean()) {
                System.out.println("Помилка: " + in.readUTF());
                return;
            }
            long size = in.readLong();
            String expected = in.readUTF();
            if (size < 0 || size > 50_000_000L) throw new IOException("Некоректний розмір архіву");
            Path tmp = Files.createTempFile(downloads, "transfer-", ".part");
            try {
                try (OutputStream file = Files.newOutputStream(tmp)) {
                    byte[] bytes = new byte[8192];
                    long left = size;
                    while (left > 0) {
                        int length = in.read(bytes, 0, (int) Math.min(bytes.length, left));
                        if (length == -1) throw new EOFException("З'єднання обірвано");
                        file.write(bytes, 0, length);
                        left -= length;
                    }
                }
                if (!ArchiveService.checksum(tmp).equalsIgnoreCase(expected))
                    throw new IOException("SHA-256 не збігається — файл пошкоджено");
                Path target = downloads.resolve(name);
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                System.out.println("Отримано: " + target.toAbsolutePath());
                System.out.println("SHA-256 збігається! Передано байтів: " + size);
            } finally {
                Files.deleteIfExists(tmp);
            }
        }
    }

    public void list() throws IOException {
        System.out.println("Доступні ZIP-архіви:");
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(shared, "*.zip")) {
            for (Path file : stream) {
                if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                    System.out.println(" - " + file.getFileName());
            }
        }
    }

    public void stop() throws IOException { if (server != null) server.close(); }
}

public class Main {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            System.out.println("Запуск: java Main <порт> <папка>");
            return;
        }
        int port = Integer.parseInt(args[0]);
        Path folder = Paths.get(args[1]);
        PeerNode node = new PeerNode(port, folder);
        ArchiveService.createDemoZip(folder.resolve("shared"));
        node.start();
        System.out.println("\nКоманди: list | get 127.0.0.1 <порт> <файл.zip> | exit");
        Scanner sc = new Scanner(System.in);
        try {
            while (true) {
                System.out.print("> ");
                if (!sc.hasNextLine()) break;
                String line = sc.nextLine().trim();
                if (line.isEmpty()) continue;
                String[] command = line.split("\\s+");
                try {
                    if (command[0].equals("exit")) break;
                    if (command[0].equals("list") && command.length == 1) node.list();
                    else if (command[0].equals("get") && command.length == 4)
                        node.download(command[1], Integer.parseInt(command[2]), command[3]);
                    else System.out.println("Спробуй: list, get 127.0.0.1 5001 backup.zip або exit");
                } catch (Exception e) {
                    System.out.println("Помилка: " + e.getMessage());
                }
            }
        } finally { node.stop(); sc.close(); }
    }
}

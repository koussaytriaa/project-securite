import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.TimeUnit;

/** Verifie que la machine fournit ce dont le projet P3 a besoin. Ne contient aucune logique du projet. */
public final class EnvCheck {
    private static final int HALT_CODE = 42;
    private static final int PORT = 6200;

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("write-then-halt")) {
            writeThenHalt(Path.of(args[1]));
            return;
        }
        boolean ok = check("JDK 17 ou plus", Runtime.version().feature() >= 17, Runtime.version().toString());
        ok &= loopback();
        ok &= durableWrite();
        System.out.println(ok ? "ENVIRONNEMENT PRET" : "ENVIRONNEMENT INCOMPLET");
        System.exit(ok ? 0 : 1);
    }

    private static boolean loopback() {
        InetAddress local = InetAddress.getLoopbackAddress();
        try (ServerSocket server = new ServerSocket(PORT, 5, local);
             Socket client = new Socket(local, PORT);
             Socket accepted = server.accept()) {
            accepted.setSoTimeout(2000);
            client.getOutputStream().write("PING\n".getBytes(StandardCharsets.UTF_8));
            String line = new BufferedReader(
                    new InputStreamReader(accepted.getInputStream(), StandardCharsets.UTF_8)).readLine();
            return check("TCP sur 127.0.0.1:" + PORT, "PING".equals(line), "recu " + line);
        } catch (IOException e) {
            return check("TCP sur 127.0.0.1:" + PORT, false, e.toString());
        }
    }

    /** Un processus enfant ecrit, force sur disque, puis s'arrete brutalement ; le parent relit. */
    private static boolean durableWrite() throws IOException, InterruptedException {
        Path file = Files.createTempFile("p3-envcheck", ".log");
        try {
            Process child = new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-cp", new File(System.getProperty("java.class.path")).getAbsolutePath(),
                    "EnvCheck", "write-then-halt", file.toString())
                    .inheritIO().start();
            if (!child.waitFor(20, TimeUnit.SECONDS)) {
                child.destroyForcibly().waitFor();
                return check("Ecriture conservee apres arret brutal", false, "delai depasse");
            }
            String content = Files.readString(file);
            return check("Ecriture conservee apres arret brutal",
                    child.exitValue() == HALT_CODE && content.equals("COMMIT\n"),
                    "code " + child.exitValue() + ", contenu " + content.trim());
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static void writeThenHalt(Path file) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
            ByteBuffer data = ByteBuffer.wrap("COMMIT\n".getBytes(StandardCharsets.UTF_8));
            while (data.hasRemaining()) {
                channel.write(data);
            }
            channel.force(true);
            Runtime.getRuntime().halt(HALT_CODE);
        }
    }

    private static boolean check(String name, boolean ok, String detail) {
        System.out.println((ok ? "[OK]    " : "[ECHEC] ") + name + " (" + detail + ")");
        return ok;
    }
}

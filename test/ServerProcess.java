import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Lance le vrai serveur dans un autre processus, pour pouvoir l'arrêter brutalement. */
public final class ServerProcess implements AutoCloseable {
    private final Process process;
    private final List<String> lines = new ArrayList<>();
    private final boolean echo;

    public ServerProcess(Path directory, boolean echo, String... options) throws Exception {
        this.echo = echo;
        Files.createDirectories(directory);
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", Path.of(System.getProperty("java.class.path")).toAbsolutePath().toString(), "ServerV0"));
        command.addAll(List.of(options));
        process = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true).start();
        Thread reader = new Thread(this::readOutput);
        reader.setDaemon(true);
        reader.start();
        waitFor("SERVEUR PRET");
    }

    /** Attend qu'une ligne contenant ce texte apparaisse dans la console du serveur. */
    public void waitFor(String text) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (position(text) < 0) {
            if (System.nanoTime() > deadline) {
                close();
                throw new IllegalStateException("jamais vu : " + text + ". Un autre serveur occupe-t-il le port 6200 ?");
            }
            Thread.sleep(10);
        }
    }

    /** Position de la première ligne contenant ce texte, ou -1. */
    public synchronized int position(String text) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains(text)) {
                return i;
            }
        }
        return -1;
    }

    public int exitCode() throws InterruptedException {
        return process.waitFor(10, TimeUnit.SECONDS) ? process.exitValue() : -1;
    }

    /** Arrêt brutal : aucun code de fermeture ne s'exécute dans le serveur. */
    @Override
    public void close() throws InterruptedException {
        process.destroyForcibly().waitFor();
    }

    private void readOutput() {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                synchronized (this) {
                    lines.add(line);
                }
                if (echo) {
                    System.out.println("    serveur | " + line);
                }
            }
        } catch (IOException e) {
            // Le processus est arrêté.
        }
    }
}

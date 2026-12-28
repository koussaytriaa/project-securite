import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Historique du client : chaque envoi est noté avant de partir, puis son issue est notée après. */
public final class History {
    public static final String NO_REPLY = "SANS_REPONSE";
    public static final String NOT_SENT = "NON_ENVOYE";

    private final Path path;

    public History(Path path) {
        this.path = path;
    }

    /** Note l'envoi et retourne son numéro. */
    public int sending(String request) throws IOException {
        return append(0, "ENVOI", request);
    }

    /** outcome : la réponse reçue, NO_REPLY ou NOT_SENT. */
    public void finished(int number, String outcome) throws IOException {
        boolean replied = !outcome.equals(NO_REPLY) && !outcome.equals(NOT_SENT);
        append(number, replied ? "REPONSE" : outcome, replied ? outcome : null);
    }

    /** Le verrou de fichier, libéré à la fermeture, protège aussi contre un client lancé dans un autre terminal. */
    private int append(int knownNumber, String kind, String text) throws IOException {
        synchronized (History.class) {
            Files.createDirectories(path.toAbsolutePath().getParent());
            try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw")) {
                file.getChannel().lock();
                byte[] content = new byte[Math.toIntExact(file.length())];
                file.readFully(content);
                int number = knownNumber != 0 ? knownNumber : 1 + (int) new String(content, StandardCharsets.UTF_8)
                        .lines().filter(line -> line.startsWith("ENVOI|")).count();
                String line = kind + "|" + number + (text == null ? "" : "|" + text) + "\n";
                file.write(line.getBytes(StandardCharsets.UTF_8));
                file.getFD().sync();
                return number;
            }
        }
    }
}

import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Fichier où l'on ajoute des lignes ; chaque ligne est forcée sur le disque avant de continuer. */
public final class Journal implements AutoCloseable {
    private final RandomAccessFile file;
    private final List<String> savedLines;
    private boolean failed = false;

    /** Ouvre le journal, relit ses lignes complètes et supprime une dernière ligne sans LF. */
    public Journal(Path path) throws IOException {
        Files.createDirectories(path.toAbsolutePath().getParent());
        file = new RandomAccessFile(path.toFile(), "rw");
        try {
            byte[] content = new byte[Math.toIntExact(file.length())];
            file.readFully(content);
            int end = content.length;
            while (end > 0 && content[end - 1] != '\n') {
                end--;
            }
            if (end < content.length) {
                file.setLength(end);
                file.getFD().sync();
            }
            file.seek(end);
            savedLines = new String(content, 0, end, StandardCharsets.UTF_8).lines().toList();
        } catch (IOException | RuntimeException e) {
            file.close();
            throw e;
        }
    }

    /** Les lignes présentes à l'ouverture. */
    public List<String> savedLines() {
        return savedLines;
    }

    /** Ne revient qu'une fois la ligne sur le disque. Après un échec, refuse toute nouvelle écriture. */
    public synchronized void append(String line) {
        if (failed) {
            throw new UncheckedIOException(new IOException("journal déjà en panne"));
        }
        try {
            file.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            file.getFD().sync();
        } catch (IOException e) {
            failed = true;
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public synchronized void close() throws IOException {
        file.close();
    }
}

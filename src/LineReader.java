import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;

/** Lit une ligne terminée par LF, avec une taille maximale et une durée maximale. */
public final class LineReader {
    private final Socket socket;
    private final InputStream input;
    private final int timeoutMillis;

    public LineReader(Socket socket, int timeoutMillis) throws IOException {
        this.socket = socket;
        this.input = new BufferedInputStream(socket.getInputStream());
        this.timeoutMillis = timeoutMillis;
    }

    /** Retourne la ligne sans LF, ou null si la connexion se ferme avant un LF. */
    public String readLine() throws IOException, Protocol.ProtocolException {
        long deadline = System.nanoTime() + timeoutMillis * 1_000_000L;
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        while (true) {
            int next = readBefore(deadline);
            if (next == -1) {
                return null;
            }
            if (next == '\n') {
                return decode(line.toByteArray());
            }
            if (line.size() == Protocol.MAX_LINE_BYTES) {
                throw new Protocol.ProtocolException("TOO_LONG");
            }
            line.write(next);
        }
    }

    private int readBefore(long deadline) throws IOException {
        long remainingMillis = (deadline - System.nanoTime()) / 1_000_000L;
        if (remainingMillis <= 0) {
            throw new SocketTimeoutException("ligne incomplète");
        }
        socket.setSoTimeout((int) remainingMillis);
        return input.read();
    }

    private static String decode(byte[] bytes) throws Protocol.ProtocolException {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new Protocol.ProtocolException("BAD_ENCODING");
        }
    }
}

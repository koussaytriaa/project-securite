import java.util.List;
import java.util.function.Consumer;

/** Interrupteur de test : arrête ou ralentit le serveur juste avant ou juste après un enregistrement. */
public record TestSwitch(String action, String point, String id) {
    public static final int CRASH_EXIT_CODE = 99;
    private static final int PAUSE_MS = 3000;
    private static final String FORMAT = "--(crash|pause)=(before-save|after-save):[A-Za-z0-9_-]{1,64}";

    /** Lit par exemple --crash=after-save:r1 */
    public static TestSwitch parse(String option) {
        if (!option.matches(FORMAT)) {
            throw new IllegalArgumentException("option invalide : " + option + " (exemple : --crash=after-save:r1)");
        }
        String[] parts = option.substring(2).split("[=:]");
        return new TestSwitch(parts[0], parts[1], parts[2]);
    }

    /** Entoure l'enregistrement avec les deux points d'arrêt. */
    public static Consumer<String> around(Consumer<String> save, List<TestSwitch> switches) {
        return line -> {
            switches.forEach(s -> s.trigger("before-save", line));
            save.accept(line);
            switches.forEach(s -> s.trigger("after-save", line));
        };
    }

    private void trigger(String reached, String line) {
        if (!point.equals(reached) || !line.startsWith("TX|" + id + "|")) {
            return;
        }
        if (action.equals("crash")) {
            ServerV0.log("ARRET BRUTAL (" + point + ") pendant " + id);
            Runtime.getRuntime().halt(CRASH_EXIT_CODE);
        }
        ServerV0.log("PAUSE (" + point + ") : " + id + " en cours de traitement");
        try {
            Thread.sleep(PAUSE_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

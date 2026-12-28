import java.util.Objects;

/** Compare un résultat attendu et un résultat obtenu, puis donne le bilan. */
public final class Check {
    private static int failures = 0;

    private Check() {}

    public static void equal(String name, Object expected, Object actual) {
        boolean ok = Objects.equals(expected, actual);
        failures += ok ? 0 : 1;
        System.out.println((ok ? "[OK]    " : "[ECHEC] ") + name + " -> " + actual
                + (ok ? "" : " (attendu : " + expected + ")"));
    }

    public static void finish() {
        System.out.println(failures == 0 ? "TOUS LES TESTS PASSENT" : failures + " TEST(S) EN ECHEC");
        System.exit(failures == 0 ? 0 : 1);
    }
}

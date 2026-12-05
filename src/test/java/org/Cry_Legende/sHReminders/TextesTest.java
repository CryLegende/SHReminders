package org.Cry_Legende.sHReminders;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TextesTest {

    private static final String[] U = {"j", "h", "min", "s"};

    @Test
    void compteARebours() {
        assertEquals("0s", Textes.compteARebours(0, U));
        assertEquals("0s", Textes.compteARebours(-5000, U));
        assertEquals("59s", Textes.compteARebours(59_999, U));
        assertEquals("1min", Textes.compteARebours(60_000, U));
        assertEquals("2h 5min 3s", Textes.compteARebours((2 * 3600 + 5 * 60 + 3) * 1000L, U));
        assertEquals("1j 1s", Textes.compteARebours((86400 + 1) * 1000L, U));
    }

    @Test
    void couleursCommeLeJeu() {
        assertEquals("§aok &z §lB", Textes.couleurs("&aok &z &LB"));
        assertEquals("fin &", Textes.couleurs("fin &"));
    }

    @Test
    void duree() {
        assertEquals("1 h 30 min", Textes.duree(5400_000));
        assertEquals("2 min 5 s", Textes.duree(125_000));
    }
}

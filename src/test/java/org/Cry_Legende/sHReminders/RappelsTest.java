package org.Cry_Legende.sHReminders;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RappelsTest {

    private static final UUID A = UUID.randomUUID();
    private static final UUID B = UUID.randomUUID();

    private static Rappel principal(UUID j, String id, long echeance) {
        return new Rappel(j, "p", id, echeance, false, true, 300_000, 2, 0, 0);
    }

    @Test
    void seulsLesRappelsDusSortent_dansLOrdre() {
        Rappels r = new Rappels();
        r.mettre(principal(A, "x", 300));
        r.mettre(principal(A, "y", 100));
        r.mettre(principal(B, "x", 200));
        assertEquals(List.of(), r.echus(50));
        List<Rappel> dus = r.echus(250);
        assertEquals(2, dus.size());
        assertEquals(100, dus.get(0).echeance());
        assertEquals(200, dus.get(1).echeance());
        assertEquals(1, r.echus(1000).size());
        assertEquals(3, r.nombre());
    }

    @Test
    void unRappelRemplaceNeSortPlusSousSonAncienneHeure() {
        Rappels r = new Rappels();
        Rappel ancien = principal(A, "x", 100);
        r.mettre(ancien);
        Rappel nouveau = principal(A, "x", 500);
        r.mettre(nouveau);
        assertEquals(List.of(), r.echus(200));
        assertSame(nouveau, r.echus(600).get(0));
        assertEquals(1, r.nombre());
    }

    @Test
    void remplacerNeToucheQuALaVersionLue() {
        Rappels r = new Rappels();
        Rappel lu = principal(A, "x", 100);
        r.mettre(lu);
        Rappel reprogramme = principal(A, "x", 900);
        r.mettre(reprogramme);
        r.remplacer(lu, null);
        assertSame(reprogramme, r.de(A, "x"));
        r.remplacer(reprogramme, null);
        assertNull(r.de(A, "x"));
        assertEquals(0, r.nombre());
    }

    @Test
    void uneRepetitionGareeAttendLaConnexion() {
        Rappels r = new Rappels();
        Rappel rep = principal(A, "x", 100).principalPasse(150);
        r.mettre(rep);
        assertSame(rep, r.echus(200).get(0));
        r.garer(rep);
        assertEquals(List.of(), r.echus(10_000));
        r.reveiller(A, 10_000);
        assertSame(rep, r.echus(10_000).get(0));
    }

    @Test
    void unRappelPasseSansRepetitionNEstJamaisDu() {
        Rappel r = new Rappel(A, "p", "x", 100, true, false, 0, 0, 0, 0);
        assertEquals(Long.MAX_VALUE, r.du());
        assertTrue(Rappel.derniere(1, 2));
        assertTrue(!Rappel.derniere(0, 2));
        assertTrue(!Rappel.derniere(5, -1));
        assertTrue(!Rappel.derniere(5, 0));
    }

    @Test
    void refaireFileRemetLesGares() {
        Rappels r = new Rappels();
        Rappel rep = principal(A, "x", 100).principalPasse(150);
        r.mettre(rep);
        r.echus(200);
        r.garer(rep);
        r.refaireFile();
        assertEquals(1, r.echus(200).size());
    }
}

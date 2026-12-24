package org.Cry_Legende.sHReminders;

import org.Cry_Legende.sHReminders.Definitions.Affiche;
import org.Cry_Legende.sHReminders.Definitions.Definition;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class AbsenceTest {

    private static final long JOUR = 86_400_000L;

    private static Definition def(String id, String clic, boolean repete) {
        Affiche a = new Affiche("", "", "m", "", clic, null, 1f, 1f);
        return new Definition(id, 0, "", a, "", "", repete, 0, 0, "", a);
    }

    private static Rappel rappel(String id, long echeance, boolean declenche) {
        return new Rappel(UUID.randomUUID(), "J", id, echeance, declenche, false, 0, 0, 0, 0);
    }

    @Test
    void seulsLesKitsPassesEtRecentsSontDits() {
        Absence absence = Absence.lire("/kits", 3);
        Map<String, Definition> defs = Map.of("Kit B", def("Kit B", "/kits", false), "Kit A", def("Kit A", "/kits", false),
                "Kit Vieux", def("Kit Vieux", "/kits", false), "Kit Futur", def("Kit Futur", "/kits", false),
                "Vote", def("Vote", "/vote", false));
        long maintenant = 10 * JOUR;
        List<Rappel> rappels = List.of(rappel("Kit B", maintenant - 1, true), rappel("Kit A", maintenant - 3 * JOUR, true),
                rappel("Kit Vieux", maintenant - 4 * JOUR, true), rappel("Kit Futur", maintenant + 1, false),
                rappel("Vote", maintenant - 1, true), rappel("Kit retire", maintenant - 1, true));
        assertEquals(List.of("Kit A", "Kit B"), absence.aDire(rappels, defs::get, maintenant));
    }

    @Test
    void zeroJourOuRepetitionNeGardeRien() {
        assertFalse(Absence.lire("/kits", 0).concerne(def("Kit", "/kits", false)));
        assertFalse(Absence.lire("/kits", 3).concerne(def("Kit", "/kits", true)));
        assertFalse(Absence.lire("", 3).concerne(def("Kit", "", false)));
    }
}

package org.Cry_Legende.sHReminders;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefinitionsTest {

    private static Definitions lire(String yaml) throws Exception {
        YamlConfiguration c = new YamlConfiguration();
        c.loadFromString(yaml);
        return Definitions.lire(c.getConfigurationSection("rappels"), Logger.getLogger("test"));
    }

    @Test
    void unIdentifiantAvecDesPointsEstUnSeulRappel() throws Exception {
        Definitions d = lire("""
                rappels:
                  "Vote N°2 (top-serveurs.net)":
                    delai-minutes: 90
                    placeholder: vote2
                    repetition:
                      active: true
                      intervalle-minutes: 5
                      nombre: 2
                  "Kit Nitro":
                    delai-minutes: 11520
                """);
        assertEquals(2, d.nombre());
        Definitions.Definition v = d.get("Vote N°2 (top-serveurs.net)");
        assertNotNull(v);
        assertNull(d.get("Vote N°2 (top-serveurs"));
        assertEquals(90 * 60_000L, v.delaiMs());
        assertTrue(v.repete());
        assertEquals(5 * 60_000L, v.intervalleMs());
        assertEquals(2, v.repetitionsMax());
        assertEquals(v, d.duPlaceholder("vote2").get(0));
        assertEquals("kitnitro", Definitions.nomPlaceholder(d.get("Kit Nitro")));
        assertEquals(d.get("Kit Nitro"), d.duPlaceholder("kitnitro").get(0));
    }

    @Test
    void valeursParDefautCommeAvant() throws Exception {
        Definitions d = lire("""
                rappels:
                  seul:
                    message: "x"
                  repete:
                    delai-minutes: 1.5
                    repetition:
                      active: true
                """);
        Definitions.Definition seul = d.get("seul");
        assertEquals(90 * 60_000L, seul.delaiMs());
        assertFalse(seul.repete());
        assertEquals(0L, seul.intervalleMs());
        assertEquals(0, seul.repetitionsMax());
        assertEquals("", seul.commande());
        assertEquals(1f, seul.affiche().volume());
        Definitions.Definition rep = d.get("repete");
        assertEquals(60_000L, rep.delaiMs());
        assertEquals(5 * 60_000L, rep.intervalleMs());
        assertEquals(-1, rep.repetitionsMax());
    }

    @Test
    void groupesNormalises() throws Exception {
        Definitions d = lire("""
                rappels:
                  a:
                    groupe: " Vote "
                  b:
                    groupe: vote
                  c:
                    delai-minutes: 1
                """);
        assertEquals("vote", d.get("a").groupe());
        assertEquals(java.util.List.of("vote"), d.groupes());
        assertTrue(Definitions.sansSon(" none "));
        assertTrue(Definitions.sansSon(""));
    }

    @Test
    void unDelaiMalEcritSeDit() throws Exception {
        YamlConfiguration c = new YamlConfiguration();
        c.loadFromString("Kit:\n  delai-minutes: \"2 jours\"\n  placeholder: kit\n");
        java.util.List<String> avis = new java.util.ArrayList<>();
        Logger journal = Logger.getAnonymousLogger();
        journal.setUseParentHandlers(false);
        journal.setFilter(ligne -> avis.add(ligne.getMessage()));
        assertEquals(90 * 60_000L, Definitions.lire(c, journal).get("Kit").delaiMs());
        assertEquals(1, avis.size(), avis.toString());
        assertTrue(avis.getFirst().contains("delai-minutes"));
    }
}

package org.Cry_Legende.sHReminders;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AncienFichierTest {

    @Test
    void lesDeuxFormatsSontLus() throws Exception {
        UUID u = UUID.randomUUID();
        String cleNouvelle = Base64.getEncoder().encodeToString((u + ":Vote N°3 (serveur-minecraft.com)").getBytes(StandardCharsets.UTF_8));
        String cleAncienne = Base64.getEncoder().encodeToString((u + ":Kit Nitro").getBytes(StandardCharsets.UTF_8));
        YamlConfiguration y = new YamlConfiguration();
        y.loadFromString(cleNouvelle + ":\n"
                + "  playerId: " + u + "\n  playerName: Joueur\n  reminderId: Vote N°3 (serveur-minecraft.com)\n"
                + "  mainTriggerTime: 1764950000000\n  mainTriggered: true\n  repeatEnabled: true\n  repeatDelay: 300000\n"
                + "  maxRepeat: 2\n  repeatCount: 1\n  nextRepeatTime: 1764950300000\n"
                + cleAncienne + ":\n  mainTriggerTime: 5\n"
                + "bW9jaw==:\n  mainTriggerTime: 5\n");
        AncienFichier.Lecture l = AncienFichier.lire(y);
        assertEquals(2, l.rappels().size());
        assertEquals(1, l.illisibles());
        Rappel v = l.rappels().get(0);
        assertEquals(u, v.joueur());
        assertEquals("Joueur", v.pseudo());
        assertEquals("Vote N°3 (serveur-minecraft.com)", v.id());
        assertTrue(v.declenche());
        assertTrue(v.repete());
        assertEquals(300000L, v.intervalleMs());
        assertEquals(2, v.repetitionsMax());
        assertEquals(1, v.repetitions());
        assertEquals(1764950300000L, v.prochaineRepetition());
        assertEquals("Kit Nitro", l.rappels().get(1).id());
    }
}

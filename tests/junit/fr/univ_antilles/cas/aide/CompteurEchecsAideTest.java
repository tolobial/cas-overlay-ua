package fr.univ_antilles.cas.aide;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Tests unitaires (JUnit 5) de la logique pure du compteur d'échecs.
 *
 * Volontairement HORS de src/test/java : l'overlay n'a pas de bloc
 * test { useJUnitPlatform() } et Gradle 9 échoue quand des sources de test
 * existent sans test découvert. Voir docs/aide-ouverture-auto.md (§ Tests).
 */
class CompteurEchecsAideTest {

    @Test
    void seuilParDefautSiAbsentOuIllisible() {
        assertEquals(3, CompteurEchecsAide.lireSeuil(null));
        assertEquals(3, CompteurEchecsAide.lireSeuil(""));
        assertEquals(3, CompteurEchecsAide.lireSeuil("   "));
        assertEquals(3, CompteurEchecsAide.lireSeuil("trois"));
        assertEquals(3, CompteurEchecsAide.lireSeuil("2.5"));
    }

    @Test
    void seuilLuEtNettoye() {
        assertEquals(5, CompteurEchecsAide.lireSeuil("5"));
        assertEquals(2, CompteurEchecsAide.lireSeuil(" 2 "));
        assertEquals(CompteurEchecsAide.PLAFOND, CompteurEchecsAide.lireSeuil("999999"));
    }

    @Test
    void seuilNulOuNegatifDesactive() {
        assertEquals(0, CompteurEchecsAide.lireSeuil("0"));
        assertEquals(0, CompteurEchecsAide.lireSeuil("-4"));
        assertFalse(CompteurEchecsAide.doitOuvrir(50, 0));
    }

    @Test
    void valeurCouranteToleranteAuxValeursInattendues() {
        assertEquals(0, CompteurEchecsAide.valeurCourante(null));
        assertEquals(0, CompteurEchecsAide.valeurCourante("3"));
        assertEquals(0, CompteurEchecsAide.valeurCourante(-7));
        assertEquals(2, CompteurEchecsAide.valeurCourante(2));
        assertEquals(CompteurEchecsAide.PLAFOND, CompteurEchecsAide.valeurCourante(Integer.MAX_VALUE));
    }

    @Test
    void incrementPlafonne() {
        assertEquals(1, CompteurEchecsAide.incrementer(null));
        assertEquals(3, CompteurEchecsAide.incrementer(2));
        assertEquals(CompteurEchecsAide.PLAFOND, CompteurEchecsAide.incrementer(CompteurEchecsAide.PLAFOND));
        assertEquals(CompteurEchecsAide.PLAFOND, CompteurEchecsAide.incrementer(Integer.MAX_VALUE));
    }

    @Test
    void ouvertureAuTroisiemeEchecAvecSeuilParDefaut() {
        Object rangee = null;
        rangee = CompteurEchecsAide.incrementer(rangee);
        assertFalse(CompteurEchecsAide.doitOuvrir((Integer) rangee, 3));
        rangee = CompteurEchecsAide.incrementer(rangee);
        assertFalse(CompteurEchecsAide.doitOuvrir((Integer) rangee, 3));
        rangee = CompteurEchecsAide.incrementer(rangee);
        assertTrue(CompteurEchecsAide.doitOuvrir((Integer) rangee, 3));
        rangee = CompteurEchecsAide.incrementer(rangee);
        assertTrue(CompteurEchecsAide.doitOuvrir((Integer) rangee, 3));
    }

    @Test
    void seuilUnOuvreDesLePremierEchec() {
        assertTrue(CompteurEchecsAide.doitOuvrir(CompteurEchecsAide.incrementer(null), 1));
        assertFalse(CompteurEchecsAide.doitOuvrir(0, 1));
    }
}

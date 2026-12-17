package fr.univ_antilles.cas.aide;

/**
 * Logique pure du compteur d'échecs qui commande l'ouverture automatique
 * du panneau d'aide (pastille « Aide » du thème ua-aide).
 *
 * Aucune dépendance (ni CAS, ni Spring) : la classe se teste seule.
 *
 * Choix :
 *  - le compteur est un entier rangé côté serveur (flowScope du webflow),
 *    jamais un cookie ni un paramètre modifiable par le navigateur ;
 *  - on ne stocke QUE ce nombre : ni identifiant saisi, ni cause d'échec ;
 *  - le compteur est plafonné pour qu'une session abusive ne puisse pas
 *    le faire déborder (aucune conséquence fonctionnelle au-delà du seuil).
 */
public final class CompteurEchecsAide {

    /** Seuil par défaut si la propriété est absente ou illisible. */
    public static final int SEUIL_PAR_DEFAUT = 3;

    /** Plafond du compteur (au-delà, il n'augmente plus). */
    public static final int PLAFOND = 1000;

    private CompteurEchecsAide() {
    }

    /**
     * Lit le seuil depuis la valeur brute de la propriété
     * cas.custom.properties.ua-aide-seuil-echecs.
     *
     * @param brut valeur brute (peut être null ou vide)
     * @return le seuil : défaut 3 si absent ou illisible ; 0 si la valeur
     *         est nulle ou négative (fonction désactivée)
     */
    public static int lireSeuil(final String brut) {
        if (brut == null || brut.isBlank()) {
            return SEUIL_PAR_DEFAUT;
        }
        try {
            final int valeur = Integer.parseInt(brut.trim());
            if (valeur <= 0) {
                return 0;
            }
            return Math.min(valeur, PLAFOND);
        } catch (final NumberFormatException e) {
            return SEUIL_PAR_DEFAUT;
        }
    }

    /**
     * Valeur courante du compteur à partir de ce qui est rangé dans le
     * flowScope (null au premier passage, ou valeur inattendue).
     *
     * @param valeurRangee valeur lue dans le flowScope
     * @return nombre d'échecs déjà comptés (0 si absent ou invalide)
     */
    public static int valeurCourante(final Object valeurRangee) {
        if (valeurRangee instanceof Integer entier && entier > 0) {
            return Math.min(entier, PLAFOND);
        }
        return 0;
    }

    /**
     * Compte un échec de plus.
     *
     * @param valeurRangee valeur lue dans le flowScope
     * @return nouveau nombre d'échecs (plafonné)
     */
    public static int incrementer(final Object valeurRangee) {
        final int courant = valeurCourante(valeurRangee);
        return courant >= PLAFOND ? PLAFOND : courant + 1;
    }

    /**
     * Faut-il ouvrir le panneau d'aide ?
     *
     * @param echecs nombre d'échecs comptés
     * @param seuil  seuil configuré (0 = désactivé)
     * @return true si le seuil est actif et atteint
     */
    public static boolean doitOuvrir(final int echecs, final int seuil) {
        return seuil > 0 && echecs >= seuil;
    }
}

package fr.univ_antilles.cas.aide;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.webflow.core.collection.MutableAttributeMap;
import org.springframework.webflow.execution.Action;
import org.springframework.webflow.execution.Event;
import org.springframework.webflow.execution.RequestContext;

/**
 * Action Spring Webflow posée en « action de sortie » (exit action) de
 * l'état realSubmit d'un flow CAS.
 *
 * Elle ne fait qu'une chose : si l'événement qui fait quitter realSubmit
 * est l'événement d'échec attendu (« authenticationFailure » pour la page
 * de connexion, « error » pour le flow mfa-esupotp), elle incrémente un
 * entier dans le flowScope et, au seuil, pose le booléen lu par le gabarit
 * Thymeleaf de la pastille d'aide.
 *
 * Garanties :
 *  - le résultat d'une action de sortie est ignoré par Spring Webflow : elle
 *    ne peut pas changer la transition ni le résultat de l'authentification ;
 *  - toute exception est interceptée : en cas de souci, l'authentification
 *    se déroule exactement comme sans cette action ;
 *  - rien n'est journalisé de la saisie (ni identifiant, ni mot de passe,
 *    ni code OTP) et rien d'autre que le nombre d'échecs n'est conservé.
 */
public class UaAideCompteurEchecsAction implements Action {

    /** Nom de l'entier rangé dans le flowScope. */
    public static final String ATTR_ECHECS = "uaAideEchecs";

    /** Nom du booléen lu par le gabarit (th:open="${uaAideOuverte}"). */
    public static final String ATTR_OUVERTE = "uaAideOuverte";

    private static final Logger LOGGER = LoggerFactory.getLogger(UaAideCompteurEchecsAction.class);

    private final String evenementEchec;

    private final int seuil;

    /**
     * @param evenementEchec identifiant de l'événement d'échec à compter
     * @param seuil          nombre d'échecs déclenchant l'ouverture (> 0)
     */
    public UaAideCompteurEchecsAction(final String evenementEchec, final int seuil) {
        this.evenementEchec = evenementEchec;
        this.seuil = seuil;
    }

    @Override
    public Event execute(final RequestContext requestContext) {
        try {
            final Event courant = requestContext.getCurrentEvent();
            if (courant != null && evenementEchec.equals(courant.getId())) {
                final MutableAttributeMap<Object> flowScope = requestContext.getFlowScope();
                final int echecs = CompteurEchecsAide.incrementer(flowScope.get(ATTR_ECHECS));
                flowScope.put(ATTR_ECHECS, echecs);
                if (CompteurEchecsAide.doitOuvrir(echecs, seuil)) {
                    flowScope.put(ATTR_OUVERTE, Boolean.TRUE);
                }
            }
        } catch (final Exception e) {
            LOGGER.debug("Compteur d'aide ignoré : {}", e.getClass().getSimpleName());
        }
        return new Event(this, "success");
    }

    public String getEvenementEchec() {
        return evenementEchec;
    }

    public int getSeuil() {
        return seuil;
    }
}

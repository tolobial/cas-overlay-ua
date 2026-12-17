package fr.univ_antilles.cas.aide;

import org.apereo.cas.configuration.CasConfigurationProperties;
import org.apereo.cas.web.flow.CasWebflowConstants;
import org.apereo.cas.web.flow.configurer.AbstractCasWebflowConfigurer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.webflow.definition.registry.FlowDefinitionRegistry;
import org.springframework.webflow.engine.Flow;
import org.springframework.webflow.engine.TransitionableState;
import org.springframework.webflow.engine.builder.support.FlowBuilderServices;
import org.springframework.webflow.execution.Action;

/**
 * Accroche le compteur d'échecs de la pastille d'aide dans le webflow CAS.
 *
 * Seules modifications apportées aux flows (aucun état, aucune transition
 * ajoutés ou modifiés) :
 *  1. flow « login », état « realSubmit » (action authenticationViaFormAction) :
 *     une action de SORTIE qui compte l'événement « authenticationFailure »
 *     (mot de passe refusé ; c'est cet événement qui mène à
 *     handleAuthenticationFailure, cf. DefaultLoginWebflowConfigurer) ;
 *  2. flow « mfa-esupotp », état « realSubmit » (action
 *     esupotpAuthenticationWebflowAction) : une action de SORTIE qui compte
 *     l'événement « error » (code refusé ; transition error → initializeLoginForm
 *     déclarée par EsupOtpMultifactorWebflowConfigurer).
 *
 * L'ordre (ORDRE = 1000, fixé par UaAideOuvertureConfiguration) place ce configurer après celui d'esup-otp (100) et de son
 * « trusted device » (101) : le flow mfa-esupotp est alors déjà construit et
 * recopié dans le registre principal par AbstractCasMultifactorWebflowConfigurer.
 *
 * Si un état n'est pas trouvé, on journalise un avertissement et on ne
 * touche à rien. AbstractCasWebflowConfigurer.initialize() intercepte de
 * toute façon les exceptions de doInitialize().
 *
 * Idempotent : le plan d'exécution du webflow est @RefreshScope ; après un
 * /actuator/refresh, les configurers sont rejoués sur les mêmes instances
 * de Flow. On ne pose donc pas une seconde action si elle est déjà là
 * (sinon chaque échec compterait double).
 */
public class UaAideOuvertureWebflowConfigurer extends AbstractCasWebflowConfigurer {

    /** Identifiant du flow MFA d'esup-otp-cas (EsupOtpMultifactorWebflowConfigurer.MFA_ESUPOTP_EVENT_ID). */
    public static final String FLOW_ID_MFA_ESUPOTP = "mfa-esupotp";

    /** Ordre d'exécution du configurer (après esup-otp : 100 et 101). */
    public static final int ORDRE = 1000;

    private static final Logger LOGGER = LoggerFactory.getLogger(UaAideOuvertureWebflowConfigurer.class);

    private final int seuil;

    public UaAideOuvertureWebflowConfigurer(final FlowBuilderServices flowBuilderServices,
                                            final FlowDefinitionRegistry flowDefinitionRegistry,
                                            final ConfigurableApplicationContext applicationContext,
                                            final CasConfigurationProperties casProperties,
                                            final int seuil) {
        super(flowBuilderServices, flowDefinitionRegistry, applicationContext, casProperties);
        this.seuil = seuil;
    }

    @Override
    protected void doInitialize() {
        if (seuil <= 0) {
            LOGGER.info("Ouverture automatique de l'aide désactivée (seuil = 0)");
            return;
        }
        accrocher(getLoginFlow(), "login", CasWebflowConstants.TRANSITION_ID_AUTHENTICATION_FAILURE);
        accrocher(getFlow(FLOW_ID_MFA_ESUPOTP), FLOW_ID_MFA_ESUPOTP, CasWebflowConstants.TRANSITION_ID_ERROR);
    }

    private void accrocher(final Flow flow, final String nomFlow, final String evenementEchec) {
        if (flow == null) {
            LOGGER.warn("Aide : flow [{}] introuvable, compteur non posé", nomFlow);
            return;
        }
        final TransitionableState etat = getState(flow, CasWebflowConstants.STATE_ID_REAL_SUBMIT);
        if (etat == null) {
            LOGGER.warn("Aide : état [{}] introuvable dans le flow [{}], compteur non posé",
                CasWebflowConstants.STATE_ID_REAL_SUBMIT, nomFlow);
            return;
        }
        for (final Action deja : etat.getExitActionList()) {
            if (deja instanceof UaAideCompteurEchecsAction) {
                LOGGER.debug("Aide : compteur déjà posé sur [{}/{}]", nomFlow, CasWebflowConstants.STATE_ID_REAL_SUBMIT);
                return;
            }
        }
        etat.getExitActionList().add(new UaAideCompteurEchecsAction(evenementEchec, seuil));
        LOGGER.info("Aide : compteur posé sur [{}/{}] (événement [{}], seuil {})",
            nomFlow, CasWebflowConstants.STATE_ID_REAL_SUBMIT, evenementEchec, seuil);
    }

    public int getSeuil() {
        return seuil;
    }
}

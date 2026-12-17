package fr.univ_antilles.cas.aide;

import org.apereo.cas.configuration.CasConfigurationProperties;
import org.apereo.cas.web.flow.CasWebflowConfigurer;
import org.apereo.cas.web.flow.CasWebflowConstants;
import org.apereo.cas.web.flow.CasWebflowExecutionPlanConfigurer;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.webflow.definition.registry.FlowDefinitionRegistry;
import org.springframework.webflow.engine.builder.support.FlowBuilderServices;

/**
 * Configuration Spring de l'ouverture automatique de la pastille d'aide.
 *
 * Référencée dans META-INF/spring/
 *   org.springframework.boot.autoconfigure.AutoConfiguration.imports
 *
 * Seuil : cas.custom.properties.ua-aide-seuil-echecs (défaut 3, 0 = désactivé).
 * Lu au démarrage : un changement de valeur demande un redémarrage de Tomcat.
 */
@AutoConfiguration
public class UaAideOuvertureConfiguration {

    /** Propriété du seuil d'échecs. */
    public static final String PROPRIETE_SEUIL = "cas.custom.properties.ua-aide-seuil-echecs";

    @Bean
    @ConditionalOnMissingBean(name = "uaAideOuvertureWebflowConfigurer")
    public CasWebflowConfigurer uaAideOuvertureWebflowConfigurer(
        @Qualifier(CasWebflowConstants.BEAN_NAME_FLOW_BUILDER_SERVICES)
        final FlowBuilderServices flowBuilderServices,
        @Qualifier(CasWebflowConstants.BEAN_NAME_FLOW_DEFINITION_REGISTRY)
        final FlowDefinitionRegistry flowDefinitionRegistry,
        final ConfigurableApplicationContext applicationContext,
        final CasConfigurationProperties casProperties) {
        final int seuil = CompteurEchecsAide.lireSeuil(
            applicationContext.getEnvironment().getProperty(PROPRIETE_SEUIL));
        final UaAideOuvertureWebflowConfigurer cfg = new UaAideOuvertureWebflowConfigurer(flowBuilderServices,
            flowDefinitionRegistry, applicationContext, casProperties, seuil);
        cfg.setOrder(UaAideOuvertureWebflowConfigurer.ORDRE);
        return cfg;
    }

    @Bean
    @ConditionalOnMissingBean(name = "uaAideOuvertureWebflowExecutionPlanConfigurer")
    public CasWebflowExecutionPlanConfigurer uaAideOuvertureWebflowExecutionPlanConfigurer(
        @Qualifier("uaAideOuvertureWebflowConfigurer")
        final CasWebflowConfigurer uaAideOuvertureWebflowConfigurer) {
        return plan -> plan.registerWebflowConfigurer(uaAideOuvertureWebflowConfigurer);
    }
}

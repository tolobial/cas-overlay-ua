# Revue indépendante — ouverture automatique de l'aide après N échecs

- Branche revue : `origin/feature/aide-ouverture-auto` (commit 8484f6f), base `origin/7.3` (7d7a86a).
- Date : 17/12/2026. Relecteur : agent de revue (n'a pas écrit le code).
- Portée : sécurité et exactitude technique du code Java, du fragment Thymeleaf,
  des messages et de la procédure d'exploitation (docs/aide-ouverture-auto.md § 7).

## Verdict

**OK pour construction et essai sur auth11**, à une condition : insérer dans la
procédure le contrôle de version B1 (lecture seule, ci-dessous) **avant** l'étape 7.3.

Le code ne contient aucun bloquant : il ne peut ni empêcher CAS de démarrer ni
modifier le parcours d'authentification (vérifié contre les sources réelles).
Le seul bloquant porte sur la procédure : elle peut produire un WAR CAS 7.3.7
alors que la production tourne, d'après les notes du projet, en 7.3.8.3
(montée de version faite pour l'avis CERTFR-2026-AVI-1150, une RCE).

## Méthode

Sources lues (dépôts GitHub clonés, pas de résumé tiers) :

- Apereo CAS **v7.3.7** et **v7.3.8.3** : `AbstractCasWebflowConfigurer`,
  `DefaultLoginWebflowConfigurer`, `AbstractCasMultifactorWebflowConfigurer`,
  `DefaultCasWebflowExecutionPlan`, `CasWebflowContextConfiguration`,
  `CasFlowHandlerAdapter`, `CasWebflowConstants`, `CasWebflowConfigurer`,
  `CasWebflowExecutionPlanConfigurer`, `AbstractAuthenticationAction`,
  `DefaultCasDelegatingWebflowEventResolver`, `WebflowExceptionTranslator`,
  `AbstractCasWebflowEventResolver`, `ClearWebflowCredentialAction`,
  `FunctionUtils`, `WebflowSessionManagementProperties`, `CasThymeleafAutoConfiguration`.
  Les fichiers utiles sont **identiques** entre 7.3.7 et 7.3.8.3 (`git diff --stat` vide) ;
  seul Thymeleaf passe de 3.1.3 à 3.1.5.
- esup-otp-cas **v2.2.0-cas_v7.3.x** : `EsupOtpConfiguration`,
  `EsupOtpMultifactorWebflowConfigurer`, `EsupOtpAuthenticationWebflowAction`,
  `EsupOtpAuthenticationWebflowEventResolver`, `EsupOtpGetTransportsAction`.
- Spring Webflow **3.0.1** (version de CAS 7.3.x) : `Transition`, `TransitionableState`,
  `ActionList`, `ActionState`, `ActionExecutor`, `RequestControlContextImpl`,
  `FlowExecutionImpl`, `AbstractMvcView`, `Event`, `RequestContext`.
- Thymeleaf **3.1.3** : `StandardConditionalFixedValueTagProcessor`, `Messages`.

Compilation : Gradle impossible (Maven Central, services.gradle.org et
maven.esup-portail.org refusés par le proxy, HTTP 403). Compilation `javac 21
-Xlint:all` des 4 classes contre des bouchons écrits à partir des signatures
réelles ci-dessus : **compile sans avertissement**. Harnais d'exécution (13 cas) :
ordre 1000, ouverture au 3e `authenticationFailure` seulement, `error` non compté
sur `login`, 3 `error` comptés sur `mfa-esupotp`, flowScope en exception avalé,
événement nul, valeur rangée invalide, flow MFA absent, `realSubmit` absent,
registre nul, seuil 0 : tous conformes.

## 1. Action de sortie sur `realSubmit` : ne peut pas modifier le parcours

Vérifié, conforme :

- `Transition.execute` (SWF 3.0.1, l. 211-228) : la cible est résolue, puis
  `sourceState.exit(context)` → `ActionList.execute` (l. 152-156) appelle
  `ActionExecutor.execute` et **ignore** le résultat. L'action renvoie toujours
  `success`, intercepte `Exception` ; seul un `Error` JVM pourrait remonter.
- L'événement courant est bien celui qui fait quitter l'état :
  `RequestControlContextImpl.handleEvent` fait `this.currentEvent = event`
  avant `flowExecution.handleEvent` (l. 208-211). CAS utilise exactement ce
  motif dans `ClearWebflowCredentialAction` (action d'entrée de
  `handleAuthenticationFailure`).
- Flow `login` : `realSubmit` → `authenticationFailure` → `handleAuthenticationFailure`
  (`DefaultLoginWebflowConfigurer#createRealSubmitAction`). L'événement est produit par
  `WebflowExceptionTranslator` pour toute `AuthenticationException`
  (compte inexistant et mauvais mot de passe : même événement).
- Flow `mfa-esupotp` : `realSubmit` (action `esupotpAuthenticationWebflowAction`)
  → `error` → `initializeLoginForm` ; `error` vient de
  `AbstractCasWebflowEventResolver#getAuthenticationFailureErrorEvent` (`eventFactory.error`).
- Constantes : `STATE_ID_REAL_SUBMIT="realSubmit"`,
  `TRANSITION_ID_AUTHENTICATION_FAILURE="authenticationFailure"`,
  `TRANSITION_ID_ERROR="error"`, `BEAN_NAME_FLOW_DEFINITION_REGISTRY="flowDefinitionRegistry"`,
  `BEAN_NAME_FLOW_BUILDER_SERVICES="flowBuilderServices"` : présentes en 7.3.7 et 7.3.8.3.
- `AbstractCasWebflowConfigurer` : `@RequiredArgsConstructor(access = PROTECTED)`
  sur (`FlowBuilderServices`, `FlowDefinitionRegistry`, `ConfigurableApplicationContext`,
  `CasConfigurationProperties`) ; `@Setter`/`@Getter` → `setOrder(int)` public ;
  `getFlow(String)` renvoie `null` si absent (pas d'exception) ; `getState(Flow,String)`
  renvoie `TransitionableState` ou `null`. Aucune méthode abstraite à implémenter.
- `initialize()` enveloppe `doInitialize()` dans `FunctionUtils.doAndHandle`, qui
  attrape `Throwable` et ne journalise qu'un avertissement : une erreur du
  configurer ne peut pas empêcher le démarrage.
- Ordre : `CasWebflowConfigurer extends Ordered` ; `DefaultCasWebflowExecutionPlan.execute`
  trie par `AnnotationAwareOrderComparator`. `defaultWebflowConfigurer` =
  `HIGHEST_PRECEDENCE`, esup-otp = 100, trust esup-otp = 101, ce configurer = 1000.
  Le plan est exécuté une seule fois (drapeau `initialized`), à la première requête
  (`CasFlowHandlerAdapter`).
- `mfa-esupotp` est bien dans le registre principal : `registerMultifactorFlowDefinitionIntoLoginFlowRegistry`
  y enregistre **la même instance** `Flow` que le registre esup-otp ; c'est cette
  instance qu'utilise l'exécution du sous-flow. Si esup-otp est absent :
  `getFlow` renvoie `null` → avertissement, rien d'autre.
- Thread-safety : l'action est partagée entre requêtes mais sans état mutable.

## 2. flowScope et stockage du webflow

- Même exécution de flow pour `realSubmit` → `handleAuthenticationFailure` →
  `initializeLoginForm` → `viewLoginForm` : le flowScope survit (nouvelles
  « snapshots » de la même exécution). `initialFlowSetupAction` est une action de
  **démarrage** du flow, non rejouée. `ClearWebflowCredentialAction` ne touche
  qu'au credential. Côté MFA, `EsupOtpGetTransportsAction` ne fait que des `put`.
- Vue : `AbstractMvcView.render` met `flowScopes()` dans le modèle → `${uaAideOuverte}`
  est visible du gabarit. Le flowScope de `login` n'est pas celui du sous-flow MFA :
  compteurs distincts, comme annoncé.
- `cas.webflow.session.storage` : défaut `false` = état côté client, signé et chiffré
  (`WebflowSessionManagementProperties`). Ajout : un `Integer` et un `Boolean`,
  quelques dizaines d'octets dans le paramètre `execution`. Rejeu d'un ancien état :
  compteur plus bas, panneau fermé, aucun enjeu. Point fort : seuls des types JDK
  sont rangés, donc un nœud resté sur l'ancien WAR désérialise l'état sans erreur.

## 3. Auto-configuration Spring

- `@AutoConfiguration` (proxyBeanMethods=false), injection par paramètres : correct.
  Même mécanisme que `UaThemeConfiguration`, déjà en service.
- Noms de beans `uaAideOuvertureWebflowConfigurer` et
  `uaAideOuvertureWebflowExecutionPlanConfigurer` : absents de CAS et d'esup-otp.
- Dépendances : `flowBuilderServices`, `flowDefinitionRegistry`,
  `CasConfigurationProperties` et `ConfigurableApplicationContext` existent toujours
  (CAS les injecte de la même façon). Plusieurs beans `CasWebflowConfigurer`
  existent déjà (esup-otp en déclare 2) : aucune injection unique non qualifiée
  ne peut casser.
- `casWebflowExecutionPlan` reçoit `List<CasWebflowExecutionPlanConfigurer>` :
  l'interface est `@FunctionalInterface`, la lambda est correcte.

## 4. Thymeleaf

- `open` figure dans `StandardConditionalFixedValueTagProcessor.ATTR_NAMES` ;
  `null`/`false` → attribut retiré, `true` → `open`. Variable absente (pages hors
  flow, erreurs Spring MVC) → `null` → pas d'exception, panneau fermé.
- Fragment : `th:if` puis `th:text` (échappé), aucun `th:utext`. `th:text` n'est
  évalué que si le seuil est atteint ; `#messages.msgOrNull(String)` existe ;
  défaut `?:` valide, littéral sans apostrophe.
- Résolution `~{fragments/ua-aide-ouverture :: message}` : même chemin que les
  fragments CAS (`templates/fragments/`), mêmes résolveurs que `fragments/footer`.

## 5. Sécurité

- Rien de saisi n'est stocké ni journalisé (seul `getClass().getSimpleName()` en DEBUG).
- Pas d'oracle : `AccountNotFoundException` et `FailedLoginException` donnent le
  même événement, donc la même ouverture ; message générique.
- Throttling : `cas-server-support-throttle` est commenté dans `build.gradle`.
  Aucun bind LDAP supplémentaire : la ppolicy n'est pas affectée.
- CSP : pas de JavaScript, pas de style en ligne.

## Constats

### BLOQUANT

**B1 — Procédure § 7.1/7.3 : risque de rétrogradation de CAS (7.3.8.3 → 7.3.7).**
`gradle.properties` l. 11 de `origin/7.3` (donc de `feature/aide-pastille` et de
cette branche) contient `cas.version=7.3.7`. D'après les notes du projet, le WAR
en service sur auth11 depuis le 30/09/2026 est en **7.3.8.3** (correctif de
l'avis CERTFR-2026-AVI-1150, RCE). Si la montée de version n'est pas dans
l'historique de `feature/aide-pastille` (modification restée sur une autre
branche locale), `./gradlew clean build` produit un CAS 7.3.7 et l'étape 7.5 le
déploie en silence sur le seul nœud qui reçoit tout le trafic. Si la modification
n'est pas commitée, le `test -z "$(git status --porcelain ...)"` de 7.2 arrête
la procédure, ce qui est sans danger mais bloque.

Correction : ajouter ce contrôle en lecture seule à la fin de 7.1, et le refaire
sur le WAR construit, à la fin de 7.3. Le déploiement ne se fait que si les
versions sont identiques. Bloc à ajouter à la fin du bloc 7.1, avant la `)` finale :

```
grep '^cas.version=' gradle.properties
unzip -l /opt/tomcat/webapps/cas.war | grep -o 'cas-server-core-api-[0-9][0-9.]*\.jar' | sort -u
```

Bloc à ajouter à la fin du bloc 7.3, avant la `)` finale :

```
V_PROD=$(unzip -l /opt/tomcat/webapps/cas.war | grep -o 'cas-server-core-api-[0-9][0-9.]*\.jar' | sort -u)
V_NEUF=$(unzip -l build/libs/cas.war | grep -o 'cas-server-core-api-[0-9][0-9.]*\.jar' | sort -u)
echo "prod=$V_PROD neuf=$V_NEUF"
test -n "$V_PROD" && test "$V_PROD" = "$V_NEUF"
```

Si les versions diffèrent, ne pas aller plus loin : reporter sur
`feature/aide-ouverture-auto-prod` le commit local qui porte `cas.version=7.3.8.3`,
puis reconstruire.

### IMPORTANT

**I1 — § 7.5 : le contrôle automatique ne teste pas le thème modifié à la main.**
docs/aide-ouverture-auto.md l. 362 : seul `/cas/login` (thème `ua` par défaut)
est testé. La partie la plus risquée est la modification manuelle du gabarit
`ua-aide` (§ 4) : une faute dans le `th:replace` donne une erreur 500 sur la page
de connexion de **tous** les services `ua-aide`, que le contrôle HTTP 200 ne voit
pas. L'essai manuel de § 7.6 la verrait, mais après coup. Correction : ajouter
au bloc 7.5, après `test "$c" = 200`, un appel à un service `ua-aide` réel
(URL à fixer par Pat) :

```
SVC='https://<service-ua-aide>/'
curl -s --resolve auth.univ-antilles.fr:443:127.0.0.1 -G --data-urlencode "service=$SVC" https://auth.univ-antilles.fr/cas/login -o /tmp/aide-auto-page.html -w 'HTTP %{http_code}\n'
grep -c '<details' /tmp/aide-auto-page.html
```

Attendu : `HTTP 200` et au moins une ligne `<details`, sans attribut `open`.

**I2 — § 7.5 : délai de 3 minutes, sans consigne si le délai est dépassé.**
l. 362 : 36 × 5 s. CAS 7.3 avec SAML IdP, OIDC et Hazelcast peut mettre plus de
3 minutes à démarrer. Si ce délai est dépassé, le bloc sort en erreur alors que
CAS démarre peut-être encore. L'opérateur risque alors un retour arrière inutile,
donc une deuxième coupure pour tout l'établissement. Correction : porter la
boucle à 60 itérations (5 min), et écrire après le bloc : « en cas d'échec, lire
`tail -n 50 /var/log/cas/cas.log` et relancer la seule boucle de contrôle avant
de décider du retour arrière (§ 7.7) ».

### MINEUR

**M1 — Le journal de contrôle ne montre jamais rien.** l. 365 : `grep "Aide : compteur"`.
Le `Root` de log4j2 est en `warn` et aucun logger `fr.univ_antilles` n'est déclaré :
les lignes INFO « compteur posé » ne sortent pas, et les WARN ne commencent pas
par « Aide : compteur » (« Aide : flow [...] introuvable », « Aide : état [...] introuvable »).
Correction : `grep -h "Aide :" /var/log/cas/cas.log | tail -n 5 || true`.
Attendu : aucune ligne (une ligne WARN = fonction inactive, CAS fonctionne).

**M2 — L'accroche n'est pas idempotente.**
`UaAideOuvertureWebflowConfigurer.java:78`. `casWebflowExecutionPlan` est
`@RefreshScope` : après un `/actuator/refresh`, le plan est recréé et les
configurers réinitialisés sur les mêmes instances `Flow`. Chaque échec serait
alors compté deux fois (ouverture au 2e échec). Pas d'effet sur l'authentification,
et CAS lui-même n'est pas idempotent ici. Diff proposé :

```diff
-        etat.getExitActionList().add(new UaAideCompteurEchecsAction(evenementEchec, seuil));
+        for (final org.springframework.webflow.execution.Action deja : etat.getExitActionList()) {
+            if (deja instanceof UaAideCompteurEchecsAction) {
+                return;
+            }
+        }
+        etat.getExitActionList().add(new UaAideCompteurEchecsAction(evenementEchec, seuil));
```

(`ActionList` implémente `Iterable<Action>` en SWF 3.0.1.)

**M3 — Retour arrière : `mv` non protégé après l'arrêt de Tomcat.** l. 408 :
si `$W/cas.war` manque (cas anormal), `set -e` sort avec Tomcat arrêté.
Correction : `if [ -f "$W/cas.war" ]; then mv "$W/cas.war" "$S/cas.war.aide-auto.$(date +%H%M%S)"; fi`.

**M4 — Échec de `cherry-pick` : reprise non décrite.** l. 233 : en cas de conflit,
la branche `feature/aide-ouverture-auto-prod` existe déjà. Après un
`git cherry-pick --abort`, relancer le bloc ne refait pas le cherry-pick et la
construction part sans la fonction. Le `grep` de 7.3 l'arrête (pipefail), donc
sans danger, mais la reprise doit être écrite : `git cherry-pick --abort`,
`git switch feature/aide-pastille`, `git branch -D feature/aide-ouverture-auto-prod`,
puis relancer 7.2.

**M5 — `cp -pn` (l. 331).** Avec coreutils 9.2 et plus, `-n` peut rendre un code
non nul quand le fichier existe, et le bloc s'arrêterait lors d'une relance.
Sans danger (aucune écriture), et sans effet sur AlmaLinux 9 (coreutils 8.32).
Version portable : `[ -e "$S/cas.war.avant-aide-auto" ] || cp -p /opt/tomcat/webapps/cas.war "$S/cas.war.avant-aide-auto"`.

**M6 — Changement de jour.** 7.4, 7.5 et 7.7 calculent `S` avec la date du jour :
une opération de nuit à cheval sur minuit fait échouer `test -s` en 7.5. C'est
sans danger mais bloque. Le doc le signale pour 7.7 seulement : le dire aussi
pour 7.5.

**M7 — `th:open` retire un `open` déjà écrit.** Si le `<details>` de la pastille
porte déjà `open` en dur, `th:open` évalué à faux le supprime. À vérifier lors
de la modification de § 4.

**M8 — Compteur MFA.** `error` sur `mfa-esupotp/realSubmit` vient aussi d'une
indisponibilité de l'API esup-otp, pas seulement d'un code faux. Le panneau
s'ouvre alors après 3 erreurs techniques, ce qui est plutôt souhaitable. À savoir.

**M9 — Autres nœuds.** Seul auth11 est traité. auth-prod2 et gpauth gardent
l'ancien WAR (les notes signalent déjà un écart de WAR sur gpauth). Aucun risque
de désérialisation (types JDK seulement). Prévoir l'alignement avant toute bascule.

**M10 — Tests JUnit hors build** (`tests/junit/`). Choix justifié (Gradle 9
sans `useJUnitPlatform`). À intégrer plus tard.

## Vérification des affirmations du rapport du développeur

| Affirmation | Statut |
|---|---|
| Résultat des actions de sortie ignoré, événement courant disponible | Vrai (SWF 3.0.1) |
| `initialize()` intercepte les exceptions de `doInitialize()` | Vrai (`doAndHandle`, `Throwable`) |
| Ordre esup-otp 100/101, tri par ordre | Vrai |
| `mfa-esupotp` recopié dans le registre principal | Vrai (même instance) |
| `error` → `initializeLoginForm` dans `mfa-esupotp` | Vrai |
| Stockage client chiffré et signé par défaut | Vrai |
| Lignes INFO visibles « si INFO » | Vrai, mais le contrôle est inutile tel quel (M1) |
| « CAS v7.3.7 (version de gradle.properties) » | Vrai pour le dépôt, mais la production serait en 7.3.8.3 (B1) ; les sources utiles sont identiques entre les deux |
| Procédure : commandes séparées des explications, pas de commentaire dans les blocs, `hostname -f` en tête, `set +o history` | Conforme |

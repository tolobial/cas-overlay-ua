# Ouverture automatique de la pastille « Aide » après N échecs

Branche : `feature/aide-ouverture-auto` (depuis `origin/7.3` = 7d7a86a).
Se pose par-dessus la branche locale d'auth11 `feature/aide-pastille`
(thème `ua-aide`), sans toucher aux fichiers de la pastille, sauf UNE ligne
modifiée et UNE ligne insérée, à faire à la main (§ 4).

## 1. Principe

Quand l'usager se trompe N fois de suite dans la même tentative de connexion
(N = 3 par défaut), la page suivante est rendue avec le `<details>` de la
pastille ouvert (attribut `open`) et un message court :

> Vous rencontrez des difficultés ? Un opérateur de la DSIN peut vous aider.

- Page de connexion : mot de passe refusé (toute erreur d'authentification).
- Page MFA esup-otp : code refusé.
- Aucun JavaScript, aucun style en ligne : CSP inchangée.
- Le compteur est un simple entier rangé côté serveur dans le **flowScope**
  du webflow CAS (la « conversation » de connexion). Pas de cookie, pas de
  paramètre modifiable, pas d'identifiant saisi conservé, pas de cause d'échec.
- Seuil : `cas.custom.properties.ua-aide-seuil-echecs` (défaut 3 ;
  0 = fonction désactivée, aucune modification du webflow). Lu au démarrage.

Fichiers ajoutés ou modifiés par la branche :

| Fichier | Rôle |
|---|---|
| `src/main/java/fr/univ_antilles/cas/aide/CompteurEchecsAide.java` | logique pure (seuil, incrément plafonné, décision), testable seule |
| `src/main/java/fr/univ_antilles/cas/aide/UaAideCompteurEchecsAction.java` | action Spring Webflow (sortie de `realSubmit`) |
| `src/main/java/fr/univ_antilles/cas/aide/UaAideOuvertureWebflowConfigurer.java` | pose l'action dans les flows `login` et `mfa-esupotp` |
| `src/main/java/fr/univ_antilles/cas/aide/UaAideOuvertureConfiguration.java` | beans Spring (configurer + plan d'exécution) |
| `src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` | + 1 ligne |
| `src/main/resources/templates/fragments/ua-aide-ouverture.html` | fragment autonome du message |
| `src/main/resources/custom_messages_fr.properties`, `custom_messages.properties` | clé `ua.aide.ouverture.message` (bloc balisé en fin de fichier) |
| `tests/junit/.../CompteurEchecsAideTest.java` | tests JUnit 5 de la logique (hors build, cf. § 6) |

## 2. Choix du point d'accroche

Lecture du code source CAS **v7.3.7** (version de `gradle.properties`) et
d'**esup-otp-cas v2.2.0-cas_v7.3.x** :

- `org.apereo.cas.web.flow.configurer.DefaultLoginWebflowConfigurer#createRealSubmitAction` :
  l'état `realSubmit` (action `authenticationViaFormAction`) a la transition
  `authenticationFailure` → `handleAuthenticationFailure`
  (`CasWebflowConstants.TRANSITION_ID_AUTHENTICATION_FAILURE`,
  `STATE_ID_HANDLE_AUTHN_FAILURE`), et `error` → `initializeLoginForm`
  (champs vides / erreur de saisie, non compté).
- `DefaultLoginWebflowConfigurer#createHandleAuthenticationFailureAction` :
  `handleAuthenticationFailure` (action `authenticationExceptionHandler`)
  aiguille selon l'exception (`FailedLoginException`,
  `AccountNotFoundException` → `initializeLoginForm` ; compte verrouillé,
  expiré… → vues dédiées). Cet état est aussi atteint depuis
  `initialAuthenticationRequestValidationCheck` et `generateServiceTicket`,
  qui ne sont pas des erreurs de mot de passe : s'y accrocher compterait
  à tort.
- `org.esupportail.cas.adaptors.esupotp.web.flow.EsupOtpMultifactorWebflowConfigurer` :
  flow `mfa-esupotp`, état `realSubmit` (action
  `esupotpAuthenticationWebflowAction`), transitions `success` → fin,
  `error` → `initializeLoginForm` → `getTransportsForm` →
  `submitCodeFormView`. L'événement `error` vient de
  `AbstractCasWebflowEventResolver#handleAuthenticationTransactionAndGrantTicketGrantingTicket`
  (`eventFactory.error(...)` sur exception d'authentification).
- `AbstractCasMultifactorWebflowConfigurer` recopie le flow `mfa-esupotp`
  dans le registre principal (`flowDefinitionRegistry`) : on le retrouve
  donc par `getFlow("mfa-esupotp")`, à condition de passer après le
  configurer d'esup-otp (ordre 100, « trusted device » 101) ; le nôtre a
  l'ordre 1000. `DefaultCasWebflowExecutionPlan#execute` trie les
  configurers par ordre (`AnnotationAwareOrderComparator`).
- Spring Webflow 3.0.1 (`org.springframework.webflow.engine.Transition#execute`,
  `TransitionableState#exit`) : à la sortie d'un état, les **actions de
  sortie** (exit actions) s'exécutent avec l'événement courant
  (`RequestContext#getCurrentEvent`) ; leur résultat est **ignoré**
  (`ActionList#execute`).

**Retenu** : une action de SORTIE sur `realSubmit`, qui ne compte que
l'événement d'échec voulu (`authenticationFailure` pour `login`, `error`
pour `mfa-esupotp`).

Pourquoi c'est le point le plus sûr :

1. Aucun état ni transition ajouté, déplacé ou remplacé : le parcours
   d'authentification est strictement le même.
2. Le résultat d'une action de sortie ne peut pas modifier la transition ;
   l'action intercepte toute exception et renvoie toujours `success`.
3. On compte exactement « mot de passe refusé » (et « code refusé »), pas
   les autres passages par `handleAuthenticationFailure`.
4. Rien ne touche au throttling CAS (d'ailleurs non inclus dans ce WAR :
   `cas-server-support-throttle` est commenté dans `build.gradle`).
5. `AbstractCasWebflowConfigurer#initialize` intercepte les exceptions de
   `doInitialize()` : si un état n'est pas trouvé (version future de CAS
   ou d'esup-otp), un avertissement est journalisé et rien n'est modifié.

## 3. Risques et parades

| Risque | Parade |
|---|---|
| Aider un attaquant (énumération de comptes, indice sur la cause) | Même événement `authenticationFailure` pour compte inexistant et mauvais mot de passe : le panneau s'ouvre pareil. Message générique, aucune cause. |
| Compteur falsifiable | Rangé dans le flowScope, côté serveur. Avec le stockage du webflow côté client (défaut CAS), l'état est chiffré et signé : on ne peut que rejouer un ancien état (compteur plus bas) ; seul effet : le panneau ne s'ouvre pas. Aucun enjeu de sécurité. |
| Données personnelles | Seul un entier et un booléen sont conservés ; aucune journalisation de la saisie. |
| Casser l'authentification | Action de sortie, résultat ignoré, exceptions interceptées (cf. § 2). |
| Débordement / session abusive | Compteur plafonné à 1000. |
| Changement de version CAS / esup-otp | État absent : avertissement au démarrage, fonction inactive, rien d'autre. |
| Le compteur « se remet à zéro » | Voulu : nouvelle tentative de connexion (nouvel onglet, nouvel accès à `/cas/login`) = nouvelle conversation. Le compteur MFA est distinct de celui du mot de passe. |
| Conflit d'application sur la pastille | Aucun fichier `ua-aide` touché. Lignes ajoutées en fin de `custom_messages*.properties` et de `AutoConfiguration.imports` : conflit seulement si la pastille modifie ces mêmes fins de fichier (`git cherry-pick`/`git am -3` le signalerait). Si la clé manque, le fragment affiche le texte par défaut. |
| Code non compilé ici contre CAS (proxy) | Une erreur de compilation fait échouer `./gradlew clean build` **avant** l'arrêt de Tomcat : rien n'est déployé. |
| Rétrogradation de CAS (WAR 7.3.7 au lieu de 7.3.8.3, correctif CERTFR-2026-AVI-1150) | La production construit avec ses modifications locales non commitées (`cas.version=7.3.8.3`), gardées et contrôlées par `cmp` ; comparaison de la version de `cas-server-core-api-*.jar` du WAR construit et du WAR en service en 7.3 et juste avant l'arrêt de Tomcat en 7.5 : refus si différentes. |
| Double comptage après `/actuator/refresh` (plan du webflow `@RefreshScope`) | Le configurer ne pose pas l'action si elle est déjà présente sur l'état (idempotent). |
| Faute dans la modification manuelle du gabarit `ua-aide` (erreur 500 sur les services ua-aide) | Contrôle HTTP automatique d'une page de service `ua-aide` en 7.6, en plus de `/cas/login`. |
| Erreurs techniques esup-otp comptées | L'événement `error` du flow MFA vient aussi d'une indisponibilité de l'API esup-otp : le panneau s'ouvre alors après 3 erreurs, ce qui est plutôt souhaitable. |
| Verrouillage du compte de test | Les 3 essais de § 7.7 comptent dans la politique de mot de passe LDAP (ppolicy) : utiliser un compte de test et vérifier le seuil de verrouillage. |

Désactivation sans reconstruire : `cas.custom.properties.ua-aide-seuil-echecs=0`
dans `/etc/cas/config/cas.properties`, puis redémarrage de Tomcat.

## 4. La ligne à modifier dans la pastille

Dans le gabarit de la pastille du thème `ua-aide` (sur auth11, sous
`src/main/resources/templates/ua-aide/`, fichier contenant le `<details>`
de la pastille), sur la balise `<details>` **extérieure** de la pastille
(celle dont le `<summary>` affiche « Aide », pas un éventuel `<details>`
imbriqué du volet tchat), **ajouter l'attribut** :

```
th:open="${uaAideOuverte}"
```

Exemple (le nom de classe réel est à reprendre tel quel) :

```
<details class="ua-aide">
```

devient :

```
<details class="ua-aide" th:open="${uaAideOuverte}">
```

Puis **insérer une ligne** juste après le `</summary>` de ce même `<details>`,
au début du panneau :

```
<div th:replace="~{fragments/ua-aide-ouverture :: message}"></div>
```

`th:open` est un attribut booléen standard de Thymeleaf : `true` → `open`
rendu, absent ou `false` → aucun attribut. Si le `<details>` porte déjà
`open` écrit en dur, le retirer : `th:open` évalué à faux le supprimerait de
toute façon, et le garder brouille la relecture (contrôle à l'étape 7.1). Si la pastille est un fragment
commun à la page de connexion et à la page MFA, la modification vaut pour
les deux. Style facultatif (à mettre dans le bloc CSS ua-aide, pas en ligne) :
la classe `.ua-aide-ouverture` est posée sur le paragraphe du message.

## 5. Ce qui a été vérifié

- Lecture des sources CAS v7.3.7, esup-otp-cas v2.2.0-cas_v7.3.x,
  Spring Webflow 3.0.1 et Thymeleaf (liste des attributs booléens,
  `open` inclus) : noms de classes, états, événements, constantes.
- `javac` sans dépendance sur `CompteurEchecsAide.java` : compile.
- `javac -Xlint:all` des quatre classes contre des **bouchons** reproduisant
  les signatures réelles (Spring Webflow, CAS, Spring) : compile sans
  avertissement ; harnais local : les 7 tests JUnit passent (exécutés par
  réflexion) et le comportement de l'action et du configurer est conforme
  (succès non compté, `error` non compté sur `login`, ouverture au 3e
  échec, seuil 0 sans effet, flow MFA absent toléré, accroche idempotente
  après rejeu du configurer).
- Revue indépendante (branche `revue-aide-ouverture-auto`,
  `docs/revues/2026-12-17-revue-aide-ouverture-auto.md`) : code sans
  bloquant ; les fichiers CAS utiles sont identiques en 7.3.7 et 7.3.8.3 ;
  corrections de procédure intégrées (B1, I1, I2, M1 à M7).
- **Non fait** : compilation Gradle contre les vraies dépendances
  (Maven Central et services.gradle.org refusés par le proxy), rendu
  Thymeleaf réel, essai dans un CAS qui tourne. La compilation réelle se
  fera à l'étape 7.3 sur auth11, en 7.3.8.3.

## 6. Tests JUnit

`tests/junit/fr/univ_antilles/cas/aide/CompteurEchecsAideTest.java` est
volontairement hors de `src/test/java` : l'overlay n'a pas de bloc
`useJUnitPlatform()` et Gradle 9 fait échouer le build quand des sources
de test existent sans test découvert. Pour les intégrer plus tard au
build : déplacer le dossier sous `src/test/java/` et ajouter à
`build.gradle` :

```
tasks.named('test') { useJUnitPlatform() }
dependencies { testRuntimeOnly 'org.junit.platform:junit-platform-launcher' }
```

## 7. Procédure sur auth11

Coupure attendue : environ 1 minute de Tomcat arrêté, puis le temps de
démarrage de CAS (jusqu'à 5 minutes).

Contexte de production à respecter : dans `/opt/cas-overlay-7.3`, la branche
locale `feature/aide-pastille` porte des **modifications locales non
commitées** de `build.gradle` et `gradle.properties` (`cas.version=7.3.8.3`,
montée de version pour l'avis CERTFR-2026-AVI-1150). La procédure les garde
telles quelles : aucun `git stash`, aucun `git checkout`/`git restore` de ces
fichiers, aucun `git commit -a`. Elles sont copiées dans la sauvegarde avant
toute opération git, et contrôlées (`cmp`) après. Le correctif ne touche ni
`build.gradle` ni `gradle.properties`.

Hypothèses à confirmer à l'étape 7.1 : unité systemd `tomcat` (sinon changer
`U=` aux étapes 7.5 et 7.8, et le nom dans le bloc de diagnostic de 7.6), WAR `/opt/tomcat/webapps/cas.war`, Apache
d'auth11 joignable sur 127.0.0.1:443 pour les contrôles `curl`.

Le jour du dossier de sauvegarde est fixé **une seule fois**, à l'étape 7.1,
dans `/usr/local/build_pp/sav/.aide-auto-jour` ; toutes les étapes suivantes
(retour arrière compris) le relisent, même après minuit ou un autre jour.
Pour une nouvelle campagne, supprimer ce fichier avant de relancer 7.1.

### 7.1 État du dépôt, sauvegardes, versions (lecture seule sur le dépôt)

Affiche la branche, les modifications locales (attendu : `build.gradle` et
`gradle.properties` seulement, rien dans l'index), la version CAS demandée
et celle du WAR en service, le ou les gabarits de la pastille, et un éventuel
attribut `open` déjà écrit en dur sur un `<details>`. Copie dans la
sauvegarde : les 2 commits de la pastille (format-patch), `build.gradle`,
`gradle.properties` et le diff des modifications locales.

```
 set +o history
hostname -f
( set -euo pipefail
case "$(hostname -f)" in auth11*|auth-prod1*) ;; *) echo "Mauvaise machine"; exit 1;; esac
R=/opt/cas-overlay-7.3
W=/opt/tomcat/webapps
mkdir -p /usr/local/build_pp/sav
[ -s /usr/local/build_pp/sav/.aide-auto-jour ] || date +%d%m%Y > /usr/local/build_pp/sav/.aide-auto-jour
J=$(cat /usr/local/build_pp/sav/.aide-auto-jour)
S="/usr/local/build_pp/sav/$J"
mkdir -p "$S/patch-aide-pastille" "$S/modifs-locales"
echo "Dossier de sauvegarde : $S"
cd "$R"
git branch --show-current
git status --short --untracked-files=no
git diff --stat
git diff --cached --stat
grep '^cas.version=' gradle.properties
git merge-base --is-ancestor 7d7a86a feature/aide-pastille
git rev-list --count 7d7a86a..feature/aide-pastille
git log --oneline 7d7a86a..feature/aide-pastille
git format-patch -o "$S/patch-aide-pastille" 7d7a86a..feature/aide-pastille
[ -e "$S/modifs-locales/gradle.properties" ] || cp -p gradle.properties "$S/modifs-locales/gradle.properties"
[ -e "$S/modifs-locales/build.gradle" ] || cp -p build.gradle "$S/modifs-locales/build.gradle"
[ -e "$S/modifs-locales/modifs-locales.diff" ] || git diff > "$S/modifs-locales/modifs-locales.diff"
sha256sum "$S/modifs-locales"/* "$S/patch-aide-pastille"/*.patch
grep -rln "<details" src/main/resources/templates/ua-aide/
grep -rnE "<details[^>]*[[:space:]]open" src/main/resources/templates/ua-aide/ || echo "Aucun open en dur sur un <details>"
unzip -l "$W/cas.war" | grep -o 'cas-server-core-api-[0-9][0-9.]*\.jar' | sort -u
ls -l "$W"
systemctl list-units --type=service --all --no-pager | grep -Ei "tomcat|cas" || true
)
```

Attendu : branche `feature/aide-pastille` ; `git status` = ` M build.gradle`
et ` M gradle.properties` ; index vide ; `cas.version=7.3.8.3` ; compte = 2 ;
WAR en service en `cas-server-core-api-…-7.3.8.3.jar` (même version que
`gradle.properties`). Si l'index n'est pas vide ou si d'autres fichiers
suivis sont modifiés : s'arrêter et examiner. Si un `<details>` de la pastille
porte déjà `open` en dur : le retirer lors de la modification de § 4
(`th:open` le gérera), sinon le panneau resterait toujours ouvert ou serait
fermé à tort.

### 7.2 Application du correctif sur une nouvelle branche locale

Crée `feature/aide-ouverture-auto-prod` depuis `feature/aide-pastille`
(les modifications locales suivent, sans être touchées) et y reporte les
commits du correctif par `cherry-pick`. Le bloc refuse de continuer si
l'index n'est pas vide ou si une modification locale porte sur un fichier
du correctif. Il vérifie ensuite, par `cmp`, que `build.gradle` et
`gradle.properties` sont identiques aux copies de 7.1.

```
 set +o history
hostname -f
( set -euo pipefail
case "$(hostname -f)" in auth11*|auth-prod1*) ;; *) echo "Mauvaise machine"; exit 1;; esac
R=/opt/cas-overlay-7.3
S="/usr/local/build_pp/sav/$(cat /usr/local/build_pp/sav/.aide-auto-jour)"
test -s "$S/modifs-locales/gradle.properties"
cd "$R"
git diff --cached --quiet
git fetch origin feature/aide-ouverture-auto:refs/remotes/origin/feature/aide-ouverture-auto
git log --oneline 7d7a86a..origin/feature/aide-ouverture-auto
COMMUNS=$(comm -12 <(git diff --name-only | sort) <(git diff --name-only 7d7a86a origin/feature/aide-ouverture-auto | sort))
test -z "$COMMUNS" || { echo "Modifications locales sur des fichiers du correctif : $COMMUNS"; exit 1; }
if git show-ref --verify --quiet refs/heads/feature/aide-ouverture-auto-prod; then git switch feature/aide-ouverture-auto-prod; else git switch -c feature/aide-ouverture-auto-prod feature/aide-pastille && git cherry-pick -x 7d7a86a..origin/feature/aide-ouverture-auto; fi
git log --oneline -4
git status --short --untracked-files=no
grep '^cas.version=' gradle.properties
cmp gradle.properties "$S/modifs-locales/gradle.properties"
cmp build.gradle "$S/modifs-locales/build.gradle"
test -f src/main/java/fr/univ_antilles/cas/aide/UaAideOuvertureConfiguration.java
)
```

Attendu : les 2 commits du correctif (« feat(ua-aide): ouverture
automatique… » et « fix(aide-auto): procédure auth11… ») au-dessus des
2 commits de la pastille ; `git status` = toujours ` M build.gradle` et
` M gradle.properties` ; `cmp` silencieux.

**En cas de conflit pendant le `cherry-pick`** (possible seulement si la
pastille a modifié la fin de `custom_messages*.properties` ou de
`AutoConfiguration.imports`) : deux voies.

Résolution : ouvrir le ou les fichiers en conflit, garder **les deux** blocs
(celui de la pastille et le bloc `UA-AIDE-OUVERTURE-AUTO` ou la ligne
`fr.univ_antilles.cas.aide.UaAideOuvertureConfiguration`), retirer les
marqueurs `<<<<<<<`, `=======`, `>>>>>>>`, puis :

```
 set +o history
hostname -f
( set -euo pipefail
cd /opt/cas-overlay-7.3
git diff --name-only --diff-filter=U
git add -- src/main/resources/custom_messages_fr.properties src/main/resources/custom_messages.properties src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports
git -c core.editor=true cherry-pick --continue
git log --oneline -4
git status --short --untracked-files=no
)
```

Abandon et reprise à zéro (la branche existant déjà, relancer 7.2 sans la
supprimer ne referait pas le `cherry-pick`) :

```
 set +o history
hostname -f
( set -euo pipefail
case "$(hostname -f)" in auth11*|auth-prod1*) ;; *) echo "Mauvaise machine"; exit 1;; esac
S="/usr/local/build_pp/sav/$(cat /usr/local/build_pp/sav/.aide-auto-jour)"
cd /opt/cas-overlay-7.3
git cherry-pick --abort || true
git switch feature/aide-pastille
git branch -D feature/aide-ouverture-auto-prod
git status --short --untracked-files=no
cmp gradle.properties "$S/modifs-locales/gradle.properties"
cmp build.gradle "$S/modifs-locales/build.gradle"
)
```

Si un `cmp` signale une différence, remettre les copies de 7.1 puis relancer 7.2 :

```
 set +o history
hostname -f
( set -euo pipefail
S="/usr/local/build_pp/sav/$(cat /usr/local/build_pp/sav/.aide-auto-jour)"
cd /opt/cas-overlay-7.3
cp -p "$S/modifs-locales/gradle.properties" gradle.properties
cp -p "$S/modifs-locales/build.gradle" build.gradle
git diff --stat
grep '^cas.version=' gradle.properties
)
```

Voie de secours si auth11 ne peut pas joindre GitHub : produire le patch
dans WSL, le copier dans Téléchargements (Windows) avec empreinte, l'envoyer
par MobaXterm dans `/tmp/aide-auto/` sur auth11, puis `git am -3`. Dans WSL
(adapter `DEPOT=` au clone local du dépôt) :

```
 set +o history
hostname -f
( set -euo pipefail
DEPOT="$HOME/cas-overlay-ua"
git -C "$DEPOT" fetch origin feature/aide-ouverture-auto:refs/remotes/origin/feature/aide-ouverture-auto
rm -rf /tmp/aide-auto && mkdir -p /tmp/aide-auto
git -C "$DEPOT" format-patch -o /tmp/aide-auto 7d7a86a..origin/feature/aide-ouverture-auto
WIN="$(wslpath "$(cmd.exe /c 'echo %USERPROFILE%' 2>/dev/null | tr -d '\r')")/Downloads/aide-auto"
mkdir -p "$WIN"
cp /tmp/aide-auto/*.patch "$WIN/"
cd "$WIN" && sha256sum *.patch | tee SHA256SUMS
)
```

Puis sur auth11 (mêmes garde-fous que la voie normale ; en cas de conflit :
résoudre comme ci-dessus puis `git am --continue`, ou `git am --abort` et
reprise à zéro) :

```
 set +o history
hostname -f
( set -euo pipefail
case "$(hostname -f)" in auth11*|auth-prod1*) ;; *) echo "Mauvaise machine"; exit 1;; esac
S="/usr/local/build_pp/sav/$(cat /usr/local/build_pp/sav/.aide-auto-jour)"
cd /tmp/aide-auto && sha256sum -c SHA256SUMS
cd /opt/cas-overlay-7.3
git diff --cached --quiet
COMMUNS=$(comm -12 <(git diff --name-only | sort) <(grep -h '^+++ b/' /tmp/aide-auto/*.patch | sed 's#^+++ b/##' | sort -u))
test -z "$COMMUNS" || { echo "Modifications locales sur des fichiers du correctif : $COMMUNS"; exit 1; }
if git show-ref --verify --quiet refs/heads/feature/aide-ouverture-auto-prod; then git switch feature/aide-ouverture-auto-prod; else git switch -c feature/aide-ouverture-auto-prod feature/aide-pastille && git am -3 /tmp/aide-auto/*.patch; fi
git log --oneline -4
git status --short --untracked-files=no
cmp gradle.properties "$S/modifs-locales/gradle.properties"
cmp build.gradle "$S/modifs-locales/build.gradle"
)
```

Ensuite, modification de la pastille (§ 4) avec l'éditeur, dans le fichier
repéré à l'étape 7.1 : ajouter `th:open="${uaAideOuverte}"` sur le
`<details>` extérieur (et retirer un `open` en dur s'il y en a un), insérer
la ligne `<div th:replace="~{fragments/ua-aide-ouverture :: message}"></div>`
après son `</summary>`. Puis contrôle et commit **de ce seul fichier**
(remplacer la valeur de `F=` par le chemin trouvé en 7.1) :

```
 set +o history
hostname -f
( set -euo pipefail
F=src/main/resources/templates/ua-aide/FICHIER-DE-LA-PASTILLE.html
cd /opt/cas-overlay-7.3
test -f "$F"
git diff --stat
git diff -- "$F"
grep -nF 'th:open="${uaAideOuverte}"' "$F"
grep -nF "fragments/ua-aide-ouverture :: message" "$F"
git commit -m "feat(ua-aide): ouverture automatique de la pastille après N échecs" -- "$F"
git status --short --untracked-files=no
)
```

Attendu : `git diff -- "$F"` = 1 ligne modifiée + 1 ligne ajoutée ; après
le commit, `git status` = toujours ` M build.gradle` et ` M gradle.properties`
(ils ne sont **pas** commités).

### 7.3 Construction et contrôle de version

Tomcat tourne pendant la construction : un échec ici n'a aucun effet sur le
service. Le bloc échoue si la version de `cas-server-core-api` du WAR
construit diffère de celle du WAR en service : dans ce cas, **ne pas
déployer** ; vérifier que `gradle.properties` porte bien `cas.version=7.3.8.3`
(sinon remettre les copies de 7.1, voir 7.2) et reconstruire.

```
 set +o history
hostname -f
( set -euo pipefail
case "$(hostname -f)" in auth11*|auth-prod1*) ;; *) echo "Mauvaise machine"; exit 1;; esac
W=/opt/tomcat/webapps
cd /opt/cas-overlay-7.3
git branch --show-current
git status --short --untracked-files=no
grep '^cas.version=' gradle.properties
./gradlew clean build || { ./gradlew --stop; exit 1; }
./gradlew --stop
ls -l build/libs/cas.war
sha256sum build/libs/cas.war
unzip -l build/libs/cas.war | grep -E "fr/univ_antilles/cas/aide/|templates/fragments/ua-aide-ouverture.html"
unzip -p build/libs/cas.war WEB-INF/classes/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports
V_PROD=$(unzip -l "$W/cas.war" | grep -o 'cas-server-core-api-[0-9][0-9.]*\.jar' | sort -u)
V_NEUF=$(unzip -l build/libs/cas.war | grep -o 'cas-server-core-api-[0-9][0-9.]*\.jar' | sort -u)
echo "prod=$V_PROD neuf=$V_NEUF"
test -n "$V_PROD"
test "$V_PROD" = "$V_NEUF"
echo "Versions identiques : déploiement possible"
)
```

Attendu : les 4 classes `fr/univ_antilles/cas/aide/*.class`, le fragment,
`fr.univ_antilles.cas.aide.UaAideOuvertureConfiguration` dans le fichier
d'imports, et « Versions identiques ».

### 7.4 Sauvegarde du WAR en service

Faite une seule fois par campagne (test explicite) : relancer le bloc ne
remplace pas le WAR d'origine.

```
 set +o history
hostname -f
( set -euo pipefail
case "$(hostname -f)" in auth11*|auth-prod1*) ;; *) echo "Mauvaise machine"; exit 1;; esac
S="/usr/local/build_pp/sav/$(cat /usr/local/build_pp/sav/.aide-auto-jour)"
mkdir -p "$S"
if [ -e "$S/cas.war.avant-aide-auto" ]; then echo "Sauvegarde déjà présente, conservée"; else cp -p /opt/tomcat/webapps/cas.war "$S/cas.war.avant-aide-auto"; fi
sha256sum /opt/tomcat/webapps/cas.war "$S/cas.war.avant-aide-auto"
ls -l "$S"
)
```

### 7.5 Pose du WAR

`autoDeploy=true` : Tomcat est toujours arrêté avant de poser le WAR. Le
contrôle de version est refait juste avant l'arrêt (refus si différent).
Le dossier déployé `webapps/cas` est déplacé dans la sauvegarde (rien ne
doit rester à côté dans `webapps/`).

```
 set +o history
hostname -f
( set -euo pipefail
case "$(hostname -f)" in auth11*|auth-prod1*) ;; *) echo "Mauvaise machine"; exit 1;; esac
U=tomcat
W=/opt/tomcat/webapps
N=/opt/cas-overlay-7.3/build/libs/cas.war
S="/usr/local/build_pp/sav/$(cat /usr/local/build_pp/sav/.aide-auto-jour)"
test -s "$S/cas.war.avant-aide-auto"
test -s "$N"
V_PROD=$(unzip -l "$W/cas.war" | grep -o 'cas-server-core-api-[0-9][0-9.]*\.jar' | sort -u)
V_NEUF=$(unzip -l "$N" | grep -o 'cas-server-core-api-[0-9][0-9.]*\.jar' | sort -u)
echo "prod=$V_PROD neuf=$V_NEUF"
test -n "$V_PROD"
test "$V_PROD" = "$V_NEUF"
cp "$N" "$W/.cas.war.nouveau"
chown --reference="$W/cas.war" "$W/.cas.war.nouveau"
chmod --reference="$W/cas.war" "$W/.cas.war.nouveau"
systemctl stop "$U"
if [ -d "$W/cas" ]; then mv "$W/cas" "$S/cas.dir.avant-aide-auto.$(date +%H%M%S)"; fi
mv "$W/.cas.war.nouveau" "$W/cas.war"
systemctl start "$U"
sha256sum "$W/cas.war" "$N"
)
```

### 7.6 Contrôle de démarrage (relançable)

Attend jusqu'à 5 minutes un HTTP 200 sur `/cas/login`, puis contrôle une
page de connexion au thème `ua-aide` (remplacer la valeur de `SVC=` par
l'URL d'un service réel au thème `ua-aide`, choisie par Pat) : HTTP 200, au
moins un `<details>`, et aucun `<details … open>` au premier affichage.
Affiche enfin les éventuelles lignes « Aide : » du journal (attendu : aucune ;
une ligne WARN signifie que la fonction est inactive, CAS fonctionne).

```
 set +o history
hostname -f
( set -euo pipefail
case "$(hostname -f)" in auth11*|auth-prod1*) ;; *) echo "Mauvaise machine"; exit 1;; esac
SVC='https://SERVICE-UA-AIDE/'
case "$SVC" in *SERVICE-UA-AIDE*) echo "Renseigner SVC"; exit 1;; esac
c=000
for i in $(seq 1 60); do c=$(curl -s -o /dev/null -w '%{http_code}' --resolve auth.univ-antilles.fr:443:127.0.0.1 https://auth.univ-antilles.fr/cas/login || true); [ "$c" = 200 ] && break; sleep 5; done
echo "/cas/login : HTTP $c"
test "$c" = 200
p=$(curl -s --resolve auth.univ-antilles.fr:443:127.0.0.1 -G --data-urlencode "service=$SVC" -o /tmp/aide-auto-page.html -w '%{http_code}' https://auth.univ-antilles.fr/cas/login)
echo "page ua-aide : HTTP $p"
test "$p" = 200
grep -c "<details" /tmp/aide-auto-page.html
! grep -Eq "<details[^>]*[[:space:]]open" /tmp/aide-auto-page.html
echo "Pastille présente et fermée"
grep -h "Aide :" /var/log/cas/cas.log | tail -n 5 || true
)
```

**Si le bloc échoue sur `/cas/login`** (HTTP différent de 200 après
5 minutes) : ne pas faire de retour arrière à la hâte. CAS peut être encore
en train de démarrer (SAML IdP, OIDC, Hazelcast). Lire la fin du journal,
puis relancer ce même bloc 7.6 (seulement le contrôle) :

```
 set +o history
hostname -f
( set -euo pipefail
systemctl status tomcat --no-pager | head -n 15
tail -n 50 /var/log/cas/cas.log
)
```

Ne décider du retour arrière (7.8) que si le journal montre une erreur de
démarrage (exception au chargement du contexte Spring, port, etc.) ou si
la seconde attente échoue aussi.

**Si `/cas/login` répond 200 mais la page `ua-aide` non** (500, ou pas de
`<details>`) : c'est presque toujours la modification manuelle du gabarit
(§ 4, faute dans `th:replace` ou `th:open`). Les services au thème `ua`
fonctionnent ; retour arrière (7.8) puis correction du gabarit.

### 7.7 Essai

Avec un compte de test, sur le service `ua-aide` choisi, dans une fenêtre
de navigation privée :

1. `https://auth.univ-antilles.fr/cas/login?service=<URL du service ua-aide>` :
   panneau d'aide fermé.
2. Trois mauvais mots de passe : après le 3e, la page revient avec le
   panneau **ouvert** et le message « Vous rencontrez des difficultés ? … ».
   Après le 1er et le 2e : panneau fermé.
3. Même essai avec un identifiant inexistant : même comportement.
4. Bon mot de passe : connexion normale, rien d'autre ne change. Sur la page
   MFA, le panneau est fermé (compteur distinct).
5. MFA : trois codes faux → panneau ouvert sur la page MFA.
6. Un service au thème `ua` (par défaut) : aucun changement visible.

Contrôle facultatif : dans le code source de la page (Ctrl+U), le
`<details>` de la pastille porte `open` seulement après le 3e échec.

### 7.8 Retour arrière

Remise du WAR sauvegardé à l'étape 7.4 et retour du dépôt sur
`feature/aide-pastille` (les modifications locales suivent, inchangées).
Le jour de la sauvegarde est relu dans `.aide-auto-jour`, quel que soit le
jour du retour arrière. Même consigne d'attente que 7.6 : jusqu'à 5 minutes.

```
 set +o history
hostname -f
( set -euo pipefail
case "$(hostname -f)" in auth11*|auth-prod1*) ;; *) echo "Mauvaise machine"; exit 1;; esac
U=tomcat
W=/opt/tomcat/webapps
S="/usr/local/build_pp/sav/$(cat /usr/local/build_pp/sav/.aide-auto-jour)"
test -s "$S/cas.war.avant-aide-auto"
systemctl stop "$U"
if [ -d "$W/cas" ]; then mv "$W/cas" "$S/cas.dir.aide-auto.$(date +%H%M%S)"; fi
if [ -f "$W/cas.war" ]; then mv "$W/cas.war" "$S/cas.war.aide-auto.$(date +%H%M%S)"; fi
cp -p "$S/cas.war.avant-aide-auto" "$W/cas.war"
systemctl start "$U"
c=000
for i in $(seq 1 60); do c=$(curl -s -o /dev/null -w '%{http_code}' --resolve auth.univ-antilles.fr:443:127.0.0.1 https://auth.univ-antilles.fr/cas/login || true); [ "$c" = 200 ] && break; sleep 5; done
echo "HTTP $c"
sha256sum "$W/cas.war" "$S/cas.war.avant-aide-auto"
cd /opt/cas-overlay-7.3 && git switch feature/aide-pastille
git status --short --untracked-files=no
cmp gradle.properties "$S/modifs-locales/gradle.properties"
test "$c" = 200
)
```

Si l'attente échoue ici aussi : même consigne qu'en 7.6 (journal, puis
nouvelle attente) avant toute autre action.

### 7.9 Après la mise en service

Seul auth11 est traité. auth-prod2 et gpauth gardent leur WAR actuel ; à
aligner avant toute bascule entre nœuds (aucun risque de désérialisation :
le flowScope ne reçoit que des types JDK).

## 8. Mise en service du 17/12/2026 sur auth11 : écarts constatés

- La pastille comptait 3 commits (a3f292e, 0dc77b0, 0beed20), pas 2 : sans effet sur le correctif.
- Conflit au `cherry-pick` dans `custom_messages.properties` (textes de la pastille et du correctif ajoutés au même endroit) : les deux blocs gardés, marqueurs retirés.
- La modification de la pastille a été faite par un `awk` contrôlé (ligne `<details class="ua-aide" th:if=` unique) puis commitée seule (c534c92 sur la branche locale `feature/aide-ouverture-auto-prod`).
- **Compilation** : `AbstractCasWebflowConfigurer` est dans `cas-server-core-webflow-api`, présent dans le WAR mais pas déclaré pour la compilation. Ligne ajoutée dans `build.gradle` (modification locale d'auth11), juste après `cas-server-support-thymeleaf` : `implementation "org.apereo.cas:cas-server-core-webflow-api"` (version fixée par le BOM). Liste des bibliothèques du WAR identique à celle du WAR en service ; version 7.3.8.3 inchangée. WAR sha256 `2e57d677b29b60e65305fa07679c40e6d134bbe50f85e2a073b59cc453181c95`.
- **Tomcat** tournait hors systemd (lancé à la main le 13/12, `cas.service` activée mais arrêtée, `tomcat.service` désactivée). Arrêt par `shutdown.sh`, puis démarrage par `systemctl start cas` : CAS tourne désormais sous `cas.service`. Les étapes 7.5 et 7.8 (`U=tomcat`) ne s'appliquent plus : utiliser `cas`.
- Coupure réelle : 09:57:03 → 09:57:50 (47 s). Page au thème ua-aide : 200, pastille fermée au premier affichage.

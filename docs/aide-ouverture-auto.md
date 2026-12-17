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
| Verrouillage du compte de test | Les 3 essais de § 7.6 comptent dans la politique de mot de passe LDAP (ppolicy) : utiliser un compte de test et vérifier le seuil de verrouillage. |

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
rendu, absent ou `false` → aucun attribut. Si la pastille est un fragment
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
  échec, seuil 0 sans effet, flow MFA absent toléré).
- **Non fait** : compilation Gradle contre les vraies dépendances
  (Maven Central et services.gradle.org refusés par le proxy), rendu
  Thymeleaf réel, essai dans un CAS qui tourne. La compilation réelle se
  fera à l'étape 7.3 sur auth11.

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

Coupure attendue : environ 1 minute (arrêt/démarrage de Tomcat).
Le nom de l'unité systemd est supposé `tomcat` : si l'étape 1 montre un
autre nom (par exemple `cas`), remplacer la valeur de `U=` aux étapes 5 et 7.
Les chemins supposés : dépôt `/opt/cas-overlay-7.3`, Tomcat
`/opt/tomcat/webapps`, sauvegardes `/usr/local/build_pp/sav/<JJMMAAAA>/`.

### 7.1 État du dépôt et sauvegarde des commits de la pastille (lecture seule sur le dépôt)

Contrôle que `feature/aide-pastille` = 7d7a86a + 2 commits, sans
modification non commitée, et sauvegarde ces 2 commits (non poussés) en
fichiers patch. Affiche aussi l'unité systemd de Tomcat.

```
 set +o history
hostname -f
( set -euo pipefail
case "$(hostname -f)" in auth11*|auth-prod1*) ;; *) echo "Mauvaise machine"; exit 1;; esac
cd /opt/cas-overlay-7.3
git branch --show-current
git status --short --untracked-files=no
git merge-base --is-ancestor 7d7a86a feature/aide-pastille
git rev-list --count 7d7a86a..feature/aide-pastille
git log --oneline 7d7a86a..feature/aide-pastille
D=$(date +%d%m%Y)
mkdir -p "/usr/local/build_pp/sav/$D/patch-aide-pastille"
git format-patch -o "/usr/local/build_pp/sav/$D/patch-aide-pastille" 7d7a86a..feature/aide-pastille
sha256sum "/usr/local/build_pp/sav/$D/patch-aide-pastille"/*.patch
grep -rln "<details" src/main/resources/templates/ua-aide/
ls -l /opt/tomcat/webapps/
systemctl list-units --type=service --all --no-pager | grep -Ei "tomcat|cas" || true
)
```

Attendu : branche `feature/aide-pastille`, aucune ligne de `git status`,
compte = 2, liste du ou des gabarits contenant le `<details>` de la pastille.

### 7.2 Application du correctif sur une nouvelle branche locale

Voie normale : récupération depuis GitHub et `cherry-pick` sur une branche
`feature/aide-ouverture-auto-prod` créée depuis `feature/aide-pastille`.
Relancer le bloc ne refait pas le `cherry-pick` si la branche existe.

```
 set +o history
hostname -f
( set -euo pipefail
case "$(hostname -f)" in auth11*|auth-prod1*) ;; *) echo "Mauvaise machine"; exit 1;; esac
cd /opt/cas-overlay-7.3
test -z "$(git status --porcelain --untracked-files=no)"
git fetch origin feature/aide-ouverture-auto:refs/remotes/origin/feature/aide-ouverture-auto
git log --oneline 7d7a86a..origin/feature/aide-ouverture-auto
if git show-ref --verify --quiet refs/heads/feature/aide-ouverture-auto-prod; then git switch feature/aide-ouverture-auto-prod; else git switch -c feature/aide-ouverture-auto-prod feature/aide-pastille && git cherry-pick -x 7d7a86a..origin/feature/aide-ouverture-auto; fi
git log --oneline -6
)
```

Voie de secours si auth11 ne peut pas joindre GitHub : produire les patchs
dans WSL, les copier dans Téléchargements (Windows) avec empreinte, les
envoyer par MobaXterm dans `/tmp/aide-auto/` sur auth11, puis `git am -3`.
Dans WSL (adapter `DEPOT=` au clone local du dépôt) :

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

Puis sur auth11, après envoi par MobaXterm dans `/tmp/aide-auto/` :

```
 set +o history
hostname -f
( set -euo pipefail
case "$(hostname -f)" in auth11*|auth-prod1*) ;; *) echo "Mauvaise machine"; exit 1;; esac
cd /tmp/aide-auto && sha256sum -c SHA256SUMS
cd /opt/cas-overlay-7.3
test -z "$(git status --porcelain --untracked-files=no)"
if git show-ref --verify --quiet refs/heads/feature/aide-ouverture-auto-prod; then git switch feature/aide-ouverture-auto-prod; else git switch -c feature/aide-ouverture-auto-prod feature/aide-pastille && git am -3 /tmp/aide-auto/*.patch; fi
git log --oneline -6
)
```

Ensuite, modification de la pastille (§ 4) avec l'éditeur, dans le fichier
repéré à l'étape 7.1 : ajouter `th:open="${uaAideOuverte}"` sur le
`<details>` extérieur et insérer la ligne
`<div th:replace="~{fragments/ua-aide-ouverture :: message}"></div>`
après son `</summary>`. Puis contrôle et commit :

```
 set +o history
hostname -f
( set -euo pipefail
cd /opt/cas-overlay-7.3
git diff --stat
git diff
grep -rnF 'th:open="${uaAideOuverte}"' src/main/resources/templates/ua-aide/
grep -rnF "fragments/ua-aide-ouverture :: message" src/main/resources/templates/ua-aide/
git commit -am "feat(ua-aide): ouverture automatique de la pastille après N échecs"
)
```

Attendu : `git diff` = 1 ligne modifiée + 1 ligne ajoutée dans le gabarit.

### 7.3 Construction

Tomcat tourne toujours pendant la construction ; un échec ici n'a aucun
effet sur le service.

```
 set +o history
hostname -f
( set -euo pipefail
case "$(hostname -f)" in auth11*|auth-prod1*) ;; *) echo "Mauvaise machine"; exit 1;; esac
cd /opt/cas-overlay-7.3
git branch --show-current
./gradlew clean build || { ./gradlew --stop; exit 1; }
./gradlew --stop
ls -l build/libs/cas.war
sha256sum build/libs/cas.war
unzip -l build/libs/cas.war | grep -E "fr/univ_antilles/cas/aide/|templates/fragments/ua-aide-ouverture.html"
unzip -p build/libs/cas.war WEB-INF/classes/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports
)
```

Attendu : les 4 classes `fr/univ_antilles/cas/aide/*.class`, le fragment,
et `fr.univ_antilles.cas.aide.UaAideOuvertureConfiguration` dans le fichier
d'imports.

### 7.4 Sauvegarde horodatée du WAR en service

La sauvegarde n'est faite qu'une fois par jour (`cp -n`) : relancer le
bloc ne remplace pas le WAR d'origine.

```
 set +o history
hostname -f
( set -euo pipefail
case "$(hostname -f)" in auth11*|auth-prod1*) ;; *) echo "Mauvaise machine"; exit 1;; esac
S="/usr/local/build_pp/sav/$(date +%d%m%Y)"
mkdir -p "$S"
cp -pn /opt/tomcat/webapps/cas.war "$S/cas.war.avant-aide-auto"
sha256sum /opt/tomcat/webapps/cas.war "$S/cas.war.avant-aide-auto"
ls -l "$S"
)
```

### 7.5 Déploiement

`autoDeploy=true` : Tomcat est toujours arrêté avant de poser le WAR.
Le dossier déployé `webapps/cas` est déplacé dans la sauvegarde (rien ne
doit rester à côté dans `webapps/`). Contrôle HTTP 200 de `/cas/login`
en local (Apache d'auth11 sur 127.0.0.1:443), certificat vérifié.

```
 set +o history
hostname -f
( set -euo pipefail
case "$(hostname -f)" in auth11*|auth-prod1*) ;; *) echo "Mauvaise machine"; exit 1;; esac
U=tomcat
W=/opt/tomcat/webapps
S="/usr/local/build_pp/sav/$(date +%d%m%Y)"
test -s "$S/cas.war.avant-aide-auto"
test -s /opt/cas-overlay-7.3/build/libs/cas.war
cp /opt/cas-overlay-7.3/build/libs/cas.war "$W/.cas.war.nouveau"
chown --reference="$W/cas.war" "$W/.cas.war.nouveau"
chmod --reference="$W/cas.war" "$W/.cas.war.nouveau"
systemctl stop "$U"
if [ -d "$W/cas" ]; then mv "$W/cas" "$S/cas.dir.avant-aide-auto.$(date +%H%M%S)"; fi
mv "$W/.cas.war.nouveau" "$W/cas.war"
systemctl start "$U"
c=000
for i in $(seq 1 36); do c=$(curl -s -o /dev/null -w '%{http_code}' --resolve auth.univ-antilles.fr:443:127.0.0.1 https://auth.univ-antilles.fr/cas/login || true); [ "$c" = 200 ] && break; sleep 5; done
echo "HTTP $c"
test "$c" = 200
grep -h "Aide : compteur" /var/log/cas/cas.log | tail -n 2 || true
)
```

Attendu : `HTTP 200`. Les lignes « Aide : compteur posé sur [login/realSubmit] »
et « [mfa-esupotp/realSubmit] » n'apparaissent que si le niveau de journal
de `fr.univ_antilles` est INFO ; leur absence n'est pas une erreur.

### 7.6 Essai

Avec un compte de test, sur un service dont le thème est `ua-aide`, dans
une fenêtre de navigation privée :

1. `https://auth.univ-antilles.fr/cas/login?service=<URL d'un service ua-aide>` :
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

### 7.7 Retour arrière

Remise du WAR sauvegardé à l'étape 7.4 et retour du dépôt sur
`feature/aide-pastille`.

```
 set +o history
hostname -f
( set -euo pipefail
case "$(hostname -f)" in auth11*|auth-prod1*) ;; *) echo "Mauvaise machine"; exit 1;; esac
U=tomcat
W=/opt/tomcat/webapps
S="/usr/local/build_pp/sav/$(date +%d%m%Y)"
test -s "$S/cas.war.avant-aide-auto"
systemctl stop "$U"
if [ -d "$W/cas" ]; then mv "$W/cas" "$S/cas.dir.aide-auto.$(date +%H%M%S)"; fi
mv "$W/cas.war" "$S/cas.war.aide-auto.$(date +%H%M%S)"
cp -p "$S/cas.war.avant-aide-auto" "$W/cas.war"
systemctl start "$U"
c=000
for i in $(seq 1 36); do c=$(curl -s -o /dev/null -w '%{http_code}' --resolve auth.univ-antilles.fr:443:127.0.0.1 https://auth.univ-antilles.fr/cas/login || true); [ "$c" = 200 ] && break; sleep 5; done
echo "HTTP $c"
test "$c" = 200
sha256sum "$W/cas.war" "$S/cas.war.avant-aide-auto"
cd /opt/cas-overlay-7.3 && git switch feature/aide-pastille
)
```

Si le retour arrière a lieu un autre jour que le déploiement, remplacer
`$(date +%d%m%Y)` par la date du déploiement (JJMMAAAA).

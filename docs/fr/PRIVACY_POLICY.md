# Politique de Confidentialité de GraffitiXR

**Dernière Mise à Jour :** 2026-12-25

HereLiesAZ a conçu l'application GraffitiXR comme une application à code source disponible (source-available) — voir le fichier LICENSE et docs/LICENSING.md du dépôt pour les conditions exactes. Ce SERVICE est fourni par HereLiesAZ gratuitement et est destiné à être utilisé tel quel.

Cette page a pour but d'informer les visiteurs concernant nos politiques relatives à la collecte, l'utilisation et la divulgation des Informations Personnelles si quiconque décide d'utiliser notre Service.

Si vous choisissez d'utiliser notre Service, vous acceptez la collecte et l'utilisation d'informations en relation avec cette politique. Les Informations Personnelles que nous collectons sont utilisées pour fournir et améliorer le Service. Nous n'utiliserons ni ne partagerons vos informations avec quiconque, sauf tel que décrit dans cette Politique de Confidentialité.

## Collecte et Utilisation des Informations

Pour une meilleure expérience lors de l'utilisation de notre Service, nous pouvons vous demander de nous fournir certaines informations personnellement identifiables, y compris, mais sans s'y limiter :

*   **Données de la Caméra :** L'application nécessite l'accès à la caméra de votre appareil pour afficher la vue de Réalité Augmentée (AR), le mode Superposition, et pour capturer des images pour les cibles de projet. Les données de la caméra sont traitées localement sur votre appareil et ne sont pas transmises à nos serveurs, sauf si vous choisissez explicitement de partager un fichier de projet. En mode RA, Google intervient dans deux cas : ARCore traite les données de la caméra pour suivre l'appareil, et les Cloud Anchors envoient à Google des données de caractéristiques visuelles de votre mur (voir « Cloud Anchors » ci-dessous).
*   **Stockage / Photos :** L'application ne demande aucune autorisation de stockage. Les images que vous ajoutez passent par le sélecteur de photos ou de fichiers du système Android, qui ne donne à l'application accès qu'au fichier que vous choisissez. Les projets sont enregistrés dans le stockage privé de l'application, et les images exportées dans la galerie photo de votre appareil.
*   **Données de Localisation (Optionnel) :** L'application ne demande l'autorisation de localisation que lorsque vous commencez à capturer une cible AR. Si vous l'accordez, l'enregistrement de capture de cette cible conserve l'endroit où elle a été prise (latitude, longitude, altitude et précision). Il est enregistré localement dans le fichier du projet et ne quitte votre appareil que si vous partagez ou exportez vous-même ce fichier de projet. Link (partager une session avec un second appareil) ne l'envoie jamais : l'autre appareil reçoit le projet sans aucune localisation.

## Rapports de Plantage

L'application publiée n'envoie jamais de rapport de plantage. Si elle plante ou se remet d'une erreur interne, un rapport est écrit dans un fichier temporaire sur votre appareil et, à l'ouverture suivante, une boîte de dialogue propose **Partager le rapport**. Rien n'est envoyé si vous ne l'utilisez pas, et vous choisissez la destination (e-mail, messagerie, etc.).

Le rapport contient :

*   si le plantage était fatal (l'application a été arrêtée) ou récupéré (intercepté, l'application a continué à fonctionner) ;
*   la date et l'heure du plantage ;
*   le fabricant et le modèle de votre appareil, ainsi que votre version d'Android ;
*   le nom de version de l'application ;
*   la pile d'appels (stack trace) de l'exception ; et
*   jusqu'aux 1 000 dernières lignes de la sortie logcat propre à l'application (limitée au processus de cette application — pas les journaux système entiers).

Seules les versions de développement (debug) disposent en plus d'un envoi facultatif dans **Paramètres > Rapports de plantage** (désactivé par défaut, et nécessitant un jeton GitHub que vous saisissez vous-même). S'il est activé, le rapport est déposé comme **issue publique** sur github.com/HereLiesAz/GraffitiXR, visible par tous.

## Fournisseurs de Services

Nous pouvons employer des sociétés tierces et des personnes pour les raisons suivantes :

*   Pour faciliter notre Service ;
*   Pour fournir le Service en notre nom ;
*   Pour effectuer des services liés au Service ; ou
*   Pour nous aider à analyser comment notre Service est utilisé.

L'isolement du sujet (suppression de l'arrière-plan) utilise **U²-Net**, un modèle intégré à l'application, entièrement sur votre appareil. Rien n'est téléchargé pour cela et aucune image ne quitte l'appareil.

Les **Traits** dessinés utilisent deux autres modèles (Informative Drawings, environ 34 Mo au total) absents de l’application. La première fois que vous activez les traits, ou ouvrez l’apprentissage en peignant, l’application demande ; si vous acceptez, ils sont téléchargés depuis huggingface.co. Les requêtes ne contiennent rien sur vous ni sur vos projets ; comme pour toute requête web, le serveur voit votre adresse IP. Ils s’exécutent ensuite entièrement sur votre appareil, hors ligne.

Sur les appareils compatibles, le mode RA fonctionne avec **Services Google Play pour la RA (ARCore)**, fournis par Google LLC et régis par les [Règles de confidentialité de Google](https://policies.google.com/privacy). ARCore traite les images de la caméra et les données des capteurs de mouvement pour suivre l'appareil ; consultez les [exigences de confidentialité d'ARCore](https://developers.google.com/ar/develop/privacy-requirements) de Google pour savoir ce qu'il collecte. Sur les appareils sans ARCore, l'application utilise son propre suivi et ARCore n'intervient jamais.

## Cloud Anchors

Sur les appareils dont ARCore prend en charge les Cloud Anchors, une fois que vous avez marqué les bords de votre mur (**Contour de surface**) et que la RA dispose d'un ancrage fiable, l'application héberge un **Cloud Anchor** ARCore afin qu'une visite ultérieure replace les bords au même endroit. L'hébergement envoie à Google des données de caractéristiques visuelles de ce mur, tirées de l'image de la caméra. Quand vous rouvrez un projet ayant un ancrage hébergé, l'application demande à ARCore de le résoudre, ce qui envoie de nouveau des données visuelles de la caméra à Google.

Rien de cela n'a lieu tant que vous ne l'avez pas autorisé. L'application le demande la première fois que vous marquez les bords d'un mur, et **Réglages → Confidentialité → Cloud Anchors** permet de le désactiver à tout moment. L'application demande que l'ancrage soit conservé 1 jour, ou 365 jours dans les versions dotées d'une clé d'API ARCore, et enregistre l'identifiant de l'ancrage dans le fichier du projet. Voir les [exigences de confidentialité d'ARCore](https://developers.google.com/ar/develop/privacy-requirements) et les [Règles de confidentialité](https://policies.google.com/privacy) de Google.

## Mises à Jour

L'application recherche une version plus récente à son démarrage, et aucun réglage ne permet de le désactiver. Une installation depuis Google Play interroge Google Play via son API de mise à jour intégrée. Toute autre installation demande à GitHub (api.github.com) la liste publique des versions de ce projet. La requête ne contient rien sur vos projets ; comme pour toute requête web, le serveur voit votre adresse IP. S'il existe une version plus récente, l'application affiche une boîte de dialogue, et rien n'est téléchargé ni installé sans que vous choisissiez d'y aller.

L'écran Paramètres comporte aussi l'entrée **Ouvrir la page des versions**, qui ouvre github.com/HereLiesAz/GraffitiXR/releases dans votre navigateur.

## Sécurité

Nous apprécions votre confiance en nous fournissant vos Informations Personnelles, c'est pourquoi nous nous efforçons d'utiliser des moyens commercialement acceptables pour les protéger. Mais rappelez-vous qu'aucune méthode de transmission sur Internet, ou méthode de stockage électronique n'est sûre et fiable à 100 %, et nous ne pouvons garantir sa sécurité absolue.

## Liens vers d'Autres Sites

Ce Service peut contenir des liens vers d'autres sites. Si vous cliquez sur un lien tiers, vous serez dirigé vers ce site. Notez que ces sites externes ne sont pas exploités par nous. Par conséquent, nous vous conseillons vivement de consulter la Politique de Confidentialité de ces sites web. Nous n'avons aucun contrôle sur le contenu, les politiques de confidentialité ou les pratiques de tout site ou service tiers et n'en assumons aucune responsabilité.

## Confidentialité des Enfants

Ces Services ne s'adressent à personne de moins de 13 ans. Nous ne collectons pas sciemment d'informations personnellement identifiables auprès d'enfants de moins de 13 ans. Dans le cas où nous découvrons qu'un enfant de moins de 13 ans nous a fourni des informations personnelles, nous les supprimons immédiatement de nos serveurs. Si vous êtes un parent ou un tuteur et que vous savez que votre enfant nous a fourni des informations personnelles, veuillez nous contacter afin que nous puissions prendre les mesures nécessaires.

## Modifications de Cette Politique de Confidentialité

Nous pouvons mettre à jour notre Politique de Confidentialité de temps à autre. Ainsi, il vous est conseillé de consulter cette page périodiquement pour tout changement. Nous vous informerons de tout changement en publiant la nouvelle Politique de Confidentialité sur cette page.

Cette politique est en vigueur à compter du 2024-01-01.

## Nous Contacter

Si vous avez des questions ou des suggestions concernant notre Politique de Confidentialité, n'hésitez pas à nous contacter sur notre dépôt GitHub : https://github.com/HereLiesAZ/GraffitiXR.


---
*Documentation mise à jour le 2026-09-04 : correction de « Open Source » en « à code source disponible » (voir LICENSE / docs/LICENSING.md). Mise à jour précédente : 2026-03-17.*

*Documentation mise à jour le 2026-09-22 : correction de la section « Données de Journal », qui décrivait les données de plantage comme collectées automatiquement et sans consentement — en réalité, l'application nécessite une activation explicite (Paramètres > Rapports de plantage, désactivée par défaut) avant qu'un rapport de plantage ne quitte l'appareil, et le rapport est déposé en tant qu'issue publique GitHub, et non envoyé à « nos serveurs ». Une section dédiée a été ajoutée pour la vérification des mises à jour via l'API GitHub, précisant qu'elle est déclenchée par l'utilisateur (bouton « Vérifier les mises à jour » dans les Paramètres), et non automatique.*

*Documentation mise à jour le 2026-12-25 : ajout de l'hébergement et de la résolution des Cloud Anchors ARCore ; correction des sections sur les mises à jour (l'application vérifie au démarrage) et les rapports de plantage (les versions publiées n'envoient jamais rien).*

*Mise à jour le 2026-12-29 : les Cloud Anchors sont désactivés tant que vous ne les autorisez pas.*

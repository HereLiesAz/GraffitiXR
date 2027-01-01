# Politique de confidentialité de GraffitiXR

**Dernière mise à jour :** 2026-12-30

**En vigueur :** 2026-12-30

HereLiesAZ a créé GraffitiXR. L'application est gratuite et son code source est consultable (source-available). Cette page dit ce qu'elle fait de vos informations.

## En bref

*   Pas de compte, pas de publicité, pas d'analyse de notre part, ni de serveur à nous.
*   Nous ne recevons ni vos images, ni vos projets, ni votre position, sauf si vous nous les envoyez vous-même.
*   Certaines fonctions envoient des données à Google, GitHub, Hugging Face, un autre téléphone ou une application de votre choix. Elles sont toutes listées ci-dessous.

## Ce qui reste sur votre téléphone

Vos projets et réglages sont enregistrés dans le stockage privé de l'application. Vous ajoutez des images avec le sélecteur de photos ou de fichiers d'Android, ou en les partageant vers l'application ; le sélecteur ne lui donne que ce que vous choisissez. Une image utilisée comme motif ou arrière-plan est réenregistrée comme nouvelle image, sans les données cachées (comme le GPS) du fichier d'origine. La suppression de l'arrière-plan se fait sur votre téléphone, avec un modèle intégré à l'application. Un grand motif est aussi conservé en taille réelle, pour montrer les détails quand le téléphone est immobile ; ses données cachées sont également retirées.

## Autorisations

*   **Appareil photo :** pour les vues RA et superposition, la capture de votre mur et la lecture d'un code Link.
*   **Position (facultative) :** voir ci-dessous.
*   **Stockage :** uniquement sous Android 9 et antérieur, demandé quand vous enregistrez une image ou un accéléré dans la galerie.
*   **Internet et état du réseau :** pour les fonctions ci-dessous qui utilisent un réseau.

## Position et orientation

L'application demande la position quand vous commencez à capturer votre Doodle en RA. Elle fonctionne sans. Si vous l'autorisez, le projet enregistre le lieu de la capture (latitude, longitude, altitude et précision). Android l'obtient par les services Google Play.

Le projet enregistre aussi la façon dont le téléphone était tenu, dont la direction de la boussole.

**Partager le projet** et Link retirent toute position de la copie envoyée. La direction de la boussole et les angles du téléphone y restent.

## Services Google Play pour la RA (ARCore)

Cette application fonctionne avec les [Services Google Play pour la RA (ARCore)](https://play.google.com/store/apps/details?id=com.google.ar.core), fournis par Google LLC et régis par les [Règles de confidentialité de Google](https://policies.google.com/privacy).

Le mode RA utilise ARCore sur les téléphones compatibles. ARCore traite les images de la caméra et les données des capteurs de mouvement pour suivre votre téléphone. Google indique qu'il collecte aussi :

*   l'identifiant de votre compte Google si vous êtes connecté, sinon un identifiant de l'appareil ;
*   des données de performance et de diagnostic sur l'application, ARCore et votre téléphone ;
*   les fonctions d'ARCore utilisées par l'application.

Google indique s'en servir pour mesurer l'usage et les performances et améliorer la RA, ne pas les partager avec des tiers et les chiffrer en transit. Voir [ce que collecte ARCore](https://developers.google.com/ar/develop/play-safety-label) et [comment Google les traite](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

## Cloud Anchors (seulement si vous l'autorisez)

Cloud Anchors replace les bords de votre mur lors d'une visite ultérieure. L'application le demande la première fois que vous marquez les bords d'un mur. Tant que vous n'avez pas accepté, rien n'est envoyé pour cela.

Pour permettre cette session, Google traitera les données des capteurs (par ex. appareil photo et position). [En savoir plus](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

*   **Ce qui est envoyé :** les données visuelles du mur prises par la caméra, avec la position du téléphone par rapport à lui, à la création de l'ancre puis quand l'application la recherche.
*   **Combien de temps :** Google indique que les données visuelles envoyées pour créer une ancre sont supprimées sous 24 heures. Google conserve l'ancre qu'il en tire. L'application demande 1 jour.
*   **L'identifiant de l'ancre** est enregistré dans le projet et suit les copies partagées.
*   **Désactiver :** Réglages → Confidentialité → Cloud Anchors. Cela arrête toute nouvelle utilisation, sans supprimer les ancres déjà créées, pas plus que la suppression d'un projet ; l'application n'a pas de bouton pour cela.
*   **En extérieur :** si vous avez aussi autorisé la position précise et que le téléphone le permet, l'application active le service Geospatial et la géométrie des bâtiments d'ARCore. Google traite votre position précise et ce que voit la caméra pour déterminer où se trouve le mur sur Terre, et indique pouvoir conserver la position sous forme anonymisée pour améliorer ses services. Cette position est enregistrée dans le projet ; les copies partagées ou envoyées par Link ne la contiennent pas. Désactiver les Cloud Anchors désactive aussi cela.

## Link (deux téléphones)

Link relie deux téléphones directement sur le même Wi-Fi ou partage de connexion. La liaison est chiffrée et rien ne passe par un serveur. L'hôte affiche un code QR ; quiconque le scanne peut se joindre, montrez-le donc seulement à des personnes de confiance.

*   L'hôte envoie le projet (sans position), son Doodle et les modifications, ainsi que des images de sa vue caméra si l'autre téléphone demande à la voir.
*   L'autre téléphone envoie ses modifications. Il envoie aussi des images de sa caméra pour aider l'hôte à suivre ; c'est activé par défaut. Désactivez-le sur ce téléphone dans les Paramètres (**Link : utiliser aussi la caméra de ce téléphone**).
*   L'autre téléphone peut garder une copie du projet.

## Partage et autres applications

Rien de ceci n'arrive sans action de votre part.

*   **Partager le projet** crée un fichier avec vos images, le Doodle, les réglages, la direction de la boussole et l'identifiant d'ancre éventuel, sans position. Vous choisissez sa destination.
*   Les images exportées et les vidéos en accéléré sont enregistrées dans votre galerie, où d'autres applications autorisées peuvent les voir.
*   L'outil **Pochoir** peut envoyer votre motif à l'application distincte Stencil Artist. Stencil Artist et Graffux peuvent renvoyer des images ou des projets. Ces applications ont leurs propres règles de confidentialité.
*   Les liens (page des versions, page d'une boutique, etc.) s'ouvrent dans votre navigateur ou l'application de la boutique.

## Rapports de plantage

L'application publiée n'envoie jamais de rapport de plantage d'elle-même. Après un plantage, elle propose **Partager le rapport** à l'ouverture suivante. Rien n'est envoyé si vous ne l'utilisez pas, et vous choisissez la destination. Le rapport contient la date, le modèle du téléphone, la version d'Android, celle de l'application, l'erreur et jusqu'à 1 000 lignes du journal de l'application, qui peuvent citer des noms de fichiers et des détails de projet. L'application n'écrit pas votre position dans son journal.

Seules les versions de développement (debug) peuvent envoyer des rapports, si le développeur l'active et saisit un jeton GitHub. Ils deviennent des tickets **publics** sur GitHub.

## Diagnostics

Si vous activez **Diagnostics et captures automatiques**, l'application enregistre sur votre téléphone des captures d'écran (qui peuvent montrer la vue de la caméra) et des mesures de suivi. **Copy + share report** y copie le texte du rapport dans le presse-papiers et permet de l'envoyer avec ces fichiers. Il contient le modèle du téléphone et la version d'Android, et aucune position.

## Mises à jour et téléchargements

*   **Recherche de mise à jour :** à chaque démarrage, l'application cherche une version plus récente. Aucun réglage ne le désactive. Une installation Google Play interroge Google Play ; les autres interrogent GitHub. Rien sur vos projets n'est envoyé. Le serveur voit votre adresse IP, comme pour toute requête web. Rien n'est installé sans votre choix.
*   **Dessin au trait :** si vous activez les traits (dans les versions qui le proposent), l'application demande avant de télécharger depuis huggingface.co un modèle d'environ 34 Mo. La requête ne contient rien sur vous ni sur vos projets ; le serveur voit votre adresse IP. Le dessin se fait ensuite sur votre téléphone.

## Sauvegardes et nouveau téléphone

Les données de l'application sont exclues de la sauvegarde cloud de Google. Si vous passez à un nouveau téléphone avec le transfert d'appareil à appareil d'Android (Android 12 et ultérieur), vos projets, positions comprises, et vos réglages y sont copiés.

## Conservation et suppression

Ce qui est sur votre téléphone reste jusqu'à ce que vous supprimiez le projet, effaciez les données de l'application ou la désinstalliez. Cela ne retire pas les fichiers exportés dans la galerie, les copies partagées ni les copies sur un téléphone relié. Nous n'avons rien à supprimer, hormis ce que vous nous envoyez, comme un rapport publié sur GitHub.

## Sécurité

Aucun moyen de stocker ou d'envoyer des données n'est totalement sûr, et nous ne pouvons pas le garantir.

## Enfants

L'application ne s'adresse pas aux enfants de moins de 13 ans et nous ne collectons pas sciemment leurs données personnelles. Si vous êtes un parent ou tuteur et pensez que votre enfant nous a envoyé des données personnelles, contactez-nous et nous supprimerons ce que nous détenons.

## Modifications

Nous pouvons mettre à jour cette politique. Les changements sont publiés sur cette page avec une nouvelle date.

## Contact

Questions ou suggestions : https://github.com/HereLiesAz/GraffitiXR/issues

# MusicManu

Application Android (Kotlin) pour musiciens, en modules (écran d'accueil `HomeActivity`) :
- **Setlists** : ranger ses PDF de paroles, préparer des setlists et les lire en plein écran avec une pédale Bluetooth ;
- **Contacts** : carnet d'organisateurs, salles, techniciens… avec photo et logo, note en étoiles, remarques,
  concerts (cachet, mode de paiement), cachet moyen et relances ;
- **Agenda** : tous les concerts à venir et passés (date, heure, lieu, contact, setlist, cachet), ajout à
  Google Agenda par l'application d'agenda du téléphone (aucune autorisation ni connexion requise).

(Anciennement « MusicPdfs » : identifiant `fr.musicpdfs` inchangé, la mise à jour garde toutes les données
et les anciennes sauvegardes s'importent toujours.)
Les images (PNG, JPEG, WebP) sont acceptées aussi, et s'enchaînent avec les PDF.

- 100 % hors ligne : aucune permission Internet, que du gratuit. Seule bibliothèque ajoutée :
  PdfBox-Android (licence Apache 2.0) pour lire le texte des PDF.
- Android 5.0 (API 21) minimum.

## Fonctions

1. **Bibliothèque** : « Importer » propose de choisir des fichiers ou **tout un dossier**
   (ex : Download/paroles, sous-dossiers compris). Pour les fichiers, on peut en cocher plusieurs. Chaque ligne affiche un badge du type : PDF en rouge, PNG / JPG en bleu. Les fichiers sont copiés dans l'application, donc ils
   restent disponibles même si l'original est supprimé. Si un document du même nom et du même
   type existe déjà, l'app demande : écraser (l'ancienne version est remplacée partout), garder les deux
   (avec un nouveau nom à saisir) ou ignorer, avec « faire pareil pour les suivants ».
2. **Setlists** : « Nouvelle setlist » (nom proposé « Setlist du <date> », modifiable), puis « Ajouter » pour cocher des
   titres. On réordonne en faisant glisser la poignée ≡, on retire avec ✕.
   
3. **▶ Lire** : tous les documents de la setlist s'enchaînent comme un seul document, en plein écran.
   Appuyer sur un titre de la liste lance la lecture à partir de ce titre (les titres d'avant restent accessibles).
   Dans le lecteur : appui court ou glissement = page suivante / précédente ;
   **appui long = menu de navigation** (début, fin, curseur rapide sur toutes les pages,
   recherche d'un mot : 3 lettres minimum, jusqu'à 20 miniatures des pages trouvées,
   on touche une miniature pour y aller). Le texte des PDF est lu une fois en arrière-plan
   (à l'import) et rangé dans la base ; les images ne sont trouvées que par leur titre.
4. **Modifier le PDF** (⋮ dans la bibliothèque, ou appui long sur un titre d'une setlist) :
   les pages en miniatures ; ✕ pour supprimer une page, appui long puis glisser pour la déplacer,
   « Ajouter des pages » : depuis la tablette (PDF ou image), depuis la bibliothèque (v11.2, `DocPicker.kt` : groupes à
   déplier, par type ou par tag, avec recherche), ou « Créer une page de texte » (ex : « Fin du titre »), placée où l'on
   veut et propre à ce document : elle n'entre pas dans la bibliothèque.
   ✂ sur une page la **coupe en deux** (`PageCut.kt`) : on place la ligne au doigt, elle s'arrête entre deux lignes de texte ; le haut
   reste, le bas va sur une nouvelle page juste après. Chaque moitié est recentrée et agrandie (1,6 fois au plus). Le texte reste du
   texte ; lumières, tempo et textes du public des pages suivantes se décalent. Un morceau peut être recoupé.
   « Enregistrer » remplace le PDF (le texte des pages est conservé) ; le menu propose aussi
   « Enregistrer une copie ».
5. **Exporter PDF** : crée un vrai fichier PDF fusionné, enregistré où vous voulez.

## Recherche, filtres et sélection multiple

- Bibliothèque : champ de recherche (sans tenir compte des accents) + filtre Tous / PDF / Images.
- Setlists : champ de recherche par nom.
- Fenêtre « Ajouter » d'une setlist : recherche + filtre par type, on touche les documents à ajouter.
- Appui long sur une ligne (bibliothèque ou setlists) : mode sélection multiple,
  avec « Tout » et « Supprimer » (et « Renommer » / « Dupliquer » quand une seule ligne est cochée).

## Scène (v7.1)

- **Retour sécurisé** : dans le lecteur, il faut appuyer deux fois sur Retour pour quitter.
- **Reprise** : la position est retenue ; en relançant une setlist depuis le début (moins de 24 h après),
  l'app propose « Reprendre » à la page où la lecture s'était arrêtée.
- **Lire à partir d'un titre** : toute la setlist est chargée, on peut revenir aux titres d'avant.
- **Verrou du tactile** (appui long › « 🔒 Verrouiller le tactile ») : seule la pédale (et les boutons de volume)
  tourne les pages. Possible seulement si une pédale est connectée. Déverrouillage : doigt appuyé 2 s sur la page,
  ou automatiquement si la pédale se déconnecte (piles vides…). Retour reste utilisable.
- **Titre suivant** : « Suivant : … » en haut à droite, discret sur toutes les pages d'un morceau, mis en avant (« ▶ », bord rouge) sur la dernière.
  Les pages d'ambiance sont sautées : c'est toujours le prochain vrai titre. À masquer dans Réglages › Scène.
- **🎵 Titres…** dans le menu du lecteur : aller directement au début d'un morceau.
- **Rogner les marges** : les marges blanches des pages sont coupées, le texte est plus gros (zone utile détectée
  sur une petite image d'essai de chaque page).
- **2 pages côte à côte** en paysage (doubles pages à partir du début de chaque titre ; la pédale avance de 2 pages).
- **⏯ Répétition** (à blanc) : les pages défilent seules (3 à 30 s par page) pour vérifier lumières et projecteur ;
  un appui ou la pédale arrête.
- **🥁 Tempo sur une page** (v10.6, `PageTempo.kt`) : appui long › « 🥁 Tempo (page)… ». Le tempo bat en bas de la page, pendant 10, 20 ou 30 s, ou toujours. BPM saisi ou tapé du doigt ; par défaut celui du titre, et il le suit s'il change. Un autre
  chiffre ne vaut que pour cette page et ne touche pas aux lumières ; au même tempo, elles et la pastille battent ensemble. Le public ne la voit pas.
  Clé `tempo_pages_<titre>` (sauvegardée ; suit les pages quand on modifie le PDF).
  **Style** (v10.7, `TempoStyle.kt`, Réglages › « Tempo sur les pages » avec aperçu animé, ou « 🎨 Style » dans la fenêtre du tempo) : rond, carré,
  métronome, 4 points ou contour de l'écran ; flash, moitié-moitié, longtemps allumé, fondu ou un temps sur deux ; trois tailles.
  Clés `tempo_shape`, `tempo_blink`, `tempo_size`.
- **Tempo au doigt** (v10.9, `TapTempo.kt`) : partout où un BPM est demandé, on tape le rythme. Un appui raté ne fausse pas le résultat, la zone bat
  ensuite au tempo trouvé pour le vérifier, et « ÷ 2 » / « × 2 » corrigent un temps sur deux.
- **⏱ Temps restant du set** (`SetTime.kt`) : chaque titre peut avoir une durée (ligne « Durée du set » de la setlist, « Suivant » passe au titre d'après ; ou appui long
  sur un titre ; ou dans la bibliothèque : appui long puis ⏱, pour un ou plusieurs titres, ou ⋮). La ligne « Durée du set » montre le total et les titres sans durée. En lecture d'une setlist, le coin en haut à
  droite montre le temps restant du set et du titre (« titre +0:20 » : dépassé). Le chrono part d'un appui dessus ou à la première page tournée ; appui : pause,
  appui long : remise à zéro. Chaque titre garde son temps déjà joué si l'on revient en arrière. À masquer dans Réglages › Scène.
  Clés `time_song_<titre>` (secondes, sauvegardée avec la bibliothèque) et `reader_set_time`.
- **🎸 Accordage et pédale Drop** (`Tuning.kt`) : pour chaque titre, l'accordage de la guitare (tout prêt ou corde par corde) et les demi-tons de la
  pédale Drop. Réglage : appui long dans le lecteur, ⋮ de la bibliothèque ou appui long dans une setlist. Sans réglage : accordage standard, pédale éteinte.
  À l'arrivée sur un titre, une bulle par chose à faire (guitare en orange, pédale en jaune, chacune avec son icône), par rapport au titre quitté,
  retour au standard et pédale à éteindre compris. Elles clignotent 4 fois (au choix), restent 5, 10, 15 ou 20 s, puis passent en miniatures en bas à
  droite. La dernière page du titre d'avant les annonce déjà. Affichage au choix (Réglages, ou fenêtre de l'accordage) : sur la page du titre, sur une
  page à part avant le titre, ou une page avant et une page après pour tout remettre. Ces pages sont calculées pendant la lecture, selon l'ordre de la
  setlist : les PDF ne changent pas. Clés `tune_alert_mode`, `tune_alert_s`, `tune_alert_blink`. Même accordage : simple rappel. « Garder l'accordage
  d'avant » pour une pause ou un titre sans guitare (d'office pour les pages d'ambiance). Clé `tuning_<titre>`, sauvegardée avec la bibliothèque.
- **🔊 Pédale de sons** (`SoundCue.kt`) : numéro de la piste à lancer (intro, son envoyé en façade) au début d'un titre et/ou en arrivant sur une page
  précise. C'est un rappel : l'app ne commande pas la pédale. Réglage : menu du lecteur, ⋮ de la bibliothèque ou appui long dans une setlist. Mêmes
  bulles que l'accordage, en premier et en cyan ; la miniature, plus grande, **clignote** jusqu'à ce qu'on la touche (piste lancée) ou qu'on tourne la page.
  Annoncée sur la page d'avant. Clé `cue_song_<titre>` (`{"start": 13, "pages": {"1": 12}}`, pages comptées depuis 0), sauvegardée avec la bibliothèque.
- (v11.8) **📻 Ampli** (`AmpRig.kt`) : numéro du rig à mettre (Kemper : « 12 », ou « 12-3 » pour performance et emplacement) et son nom facultatif, au début
  d'un titre et/ou à partir d'une page. Un rig reste en place jusqu'au changement suivant : bulle verte seulement quand il change, comparé à la page
  quittée, puis miniature ; un titre sans rig garde celui d'avant. Annoncé sur la page d'avant. C'est un rappel : l'app ne commande pas l'ampli.
  Clé `rig_song_<titre>` (`{"start": {"n": "12", "name": "Crunch"}, "pages": {"1": {"n": "14"}}}`), sauvegardée avec la bibliothèque.
- **Mode concert** (Réglages › Scène) : luminosité au maximum et/ou « Ne pas déranger » pendant la lecture
  (autorisation Android demandée une fois ; le mode d'avant est rétabli en sortant).
- **Accueil** : bouton « ▶ Ce soir / date : setlist » qui lance la setlist du prochain concert ; rappel de sauvegarde
  après 30 jours sans « Exporter tout » (repoussable de 7 jours).
- Réglages regroupés : « 🎤 Scène » en premier, puis Sauvegarde, puis le reste.
- Clés : `reader_crop`, `reader_two_pages`, `reader_next_title`, `reader_max_brightness`, `reader_dnd`,
  `reader_rehearsal_s` (préférences `settings`, sauvegardées) ; reprise et date de sauvegarde dans les
  préférences `local` (propres à l'appareil, non sauvegardées). Code : `Stage.kt`.

## Contrôle avant concert (`CheckActivity.kt`, `PreCheck.kt`, `Pedal.kt`)

Un écran qui dit en vert ou en rouge ce qui est prêt, avec un bouton pour réparer. Ouvert depuis l'accueil (à côté de « ▶ Ce soir »),
une setlist (« Contrôle ») ou « Plus ». Par défaut : la setlist du prochain concert. Gris : pas utilisé, ne compte pas.
- **Boîtier lumière** : répond-il à l'adresse réglée (ArtPoll, page web ou écho) ; envoi désactivé alors que des titres ont des lumières ;
  adresses DMX qui se chevauchent. Les projecteurs ne répondent jamais : « Allumer 3 secondes » les montre.
- **Télé** : 10 questions, même exigence que « Vérifier la liaison » ; si elle a changé d'adresse, elle est recherchée et retenue.
- **Pédale** : connectée, pile si elle la donne (Android 12), et essai en appuyant dessus. (v12.4) Dit aussi si elle transmet l'appui maintenu.
- **Batterie** : rouge sous 50 % (20 % si branchée) ou en économie d'énergie.
- **Fichiers** : chaque page de la setlist s'ouvre ; lumières ou images du public supprimées.

## Pédale Bluetooth

| Page suivante | Page précédente |
|---|---|
| Page Down, flèche droite / bas, Espace, Entrée, piste suivante, volume − | Page Up, flèche gauche / haut, Retour arrière, piste précédente, volume + |

Toucher la moitié droite / gauche de l'écran fait la même chose.

(v12.4, `PedalHold` dans `Pedal.kt`) **Rester appuyé** sur l'un ou l'autre côté lance l'effet « Flash » tant que le pied reste posé, sans tourner la page.
L'appui court tourne la page au relâchement ; le flash part après 0,4 s. Une pédale qui envoie appui et relâchement d'un coup tourne les pages comme
avant, sans flash. Lumières désactivées, ou réglage « Pédale : rester appuyé… » éteint : la page tourne dès l'appui. Le flash se change dans
Lumières › Effets (« Flash »).

## Données

- PDF : dossier privé de l'application (`files/pdfs/`).
- Titres et setlists : base SQLite locale `musicpdfs.db` (intégrée à Android).

## Créer une page

Bibliothèque → « ✎ Créer une page » : page A4 avec un fond de couleur au choix (10 couleurs ou la sienne), image de fond (logos,
fonds importés ou nouvelle image) avec transparence et taille, gros texte centré (taille, couleur,
gras). « Créer le PDF » → nom → le PDF est ajouté à la bibliothèque (`PageDesignerActivity.kt`).

### Pages d'ambiance lumière (v10.5, `AmbiancePages.kt`)

« ✎ Créer une page » › « 💡 Page d'ambiance » : on choisit une lumière (ambiance, scénario ou enchaînement), la page prend sa couleur et son nom.
Quand on y arrive en lecture, l'éclairage change et reste jusqu'à la page ou au titre qui en choisit un autre.
- (v10.8) « ✨ Toutes mes lumières » crée d'un coup une page par ambiance (et « Éteint »), scénario et enchaînement qui n'en a pas encore, rangées
  au choix sous les tags Ambiances, Scénarios et Enchaînements. À relancer après avoir ajouté des lumières : seules les manquantes sont créées.
- Autour d'un morceau : appui long sur un titre de la setlist › « 💡 Page d'ambiance avant / après ce titre… » (ou « ＋ Ajouter »). La même page peut
  revenir plusieurs fois dans une setlist. Elle ne compte pas comme un titre (nombre de titres, statistiques).
- Au milieu des paroles : « Modifier le PDF » › « ＋ Ajouter des pages » › « 💡 Une page d'ambiance lumière », puis la place voulue.
- Modifier un PDF déplace maintenant ses réglages avec ses pages (lumières, y compris propres à une setlist, image et texte pour le public).
- C'est un PDF d'une page ; clé `dmx_amb_<titre>` (rangs des pages d'ambiance), lumière dans `dmx_song_<titre>`. Filtre 💡 dans la bibliothèque.
- Lecteur : toujours seule à l'écran (même avec 2 pages côte à côte), jamais rognée ; son texte n'est pas envoyé au public en mode Paroles.
- Les pages PDF à fond de couleur vive ou sombre gardent leurs couleurs en mode sombre (`ownPaper`).

## Tags

- Réglages → section « Tags » : créer, modifier, supprimer des tags (une icône parmi une liste,
  dont des icônes dessinées PDF / Paroles / Accordage / Désaccordage, et/ou un texte).
- Bibliothèque : ⋮ → « Tags… » pour un document, ou sélection multiple → « 🏷 Tags » pour en
  ajouter / retirer sur plusieurs documents. Les tags s'affichent sous le titre.
- Filtres : « 🏷 Tags ▾ » (plusieurs tags + « Sans tag ») et bascule « ☰ Liste » / « ▤ Par tag »
  (lignes regroupées sous chaque tag). La recherche trouve aussi le texte des tags.

## Miniatures

Chaque ligne de document (bibliothèque, setlist, fenêtre « Ajouter ») montre à droite une miniature :
l'image elle-même, ou la première et la dernière page du PDF. Dans « Mes setlists », la première page
du premier titre et la dernière page du dernier titre. Les miniatures sont gardées en cache (`Thumbs.kt`).

## Versions propres à une setlist

Une setlist pointe vers les documents de la bibliothèque. Appui long sur un titre de la setlist :
- « Modifier pour cette setlist seulement » : crée une copie utilisée uniquement par cette setlist
  (marquée « ✎ modifié pour cette setlist »), absente de la bibliothèque ;
- « Modifier l'original » : modifie le document de la bibliothèque (visible partout où il est lié) ;
- « Revenir à la version de la bibliothèque » : supprime la copie et reprend l'original.
Supprimer un document de la bibliothèque conserve ses copies de setlist ; supprimer une setlist ou en
retirer le titre supprime sa copie ; dupliquer une setlist duplique ses copies. Champs `owner` / `origin`
de la table `songs` (base v5), inclus dans la sauvegarde.

## Compression (`Compressor.kt`)

Réduit la taille des documents, hors ligne : dans les PDF, les images sont réduites à ~150 ppp et
réenregistrées en JPEG (qualité 75) ; texte, polices et dessins vectoriels intacts ; objets inutilisés retirés.
Images : 2400 px maximum. L'original est gardé si le gain est inférieur à 5 % (ou 20 Ko), ou si le résultat
ne s'ouvre pas. Accès : ⋮ › « Compresser » (un document ou une sélection), Réglages › « Compresser tous les
documents », et automatiquement à l'import (case à cocher dans les Réglages, activée par défaut).

## Module Contacts (`ContactsActivity`, `ContactEditActivity`)

Liste avec recherche (nom, organisation, adresse, remarques, lieux des concerts), tri par nom, note ou
dernier concert, bouton 📞 sur chaque ligne, sélection multiple pour supprimer. Fiche : nom, organisation /
salle, téléphone, e-mail, adresse, note 1 à 5 étoiles, remarques, et liste des concerts faits (date, lieu,
remarques). Boutons Appeler / SMS / E-mail / Plan : ouvrent les applications d'Android (aucune autorisation
nécessaire). Enregistrement automatique. Tables `contacts` et `contact_events` (base v6), incluses dans la
sauvegarde, le transfert Bluetooth et la vérification.

## Affichages d'une setlist (`SetlistActivity.kt`)

- Bouton ▦ en haut : Détaillé (miniatures), Grille compacte (3 cases par ligne sur téléphone, 5 sur tablette), Lignes (une ligne fine par titre). Choix mémorisé (`setlist_view`).
- Partout : ≡ pour glisser, ✕ pour retirer ; appui long : déplacer à la position N, mettre en premier / en dernier, aperçu, modifier…

## Module Concerts / agenda (`AgendaActivity.kt`)

- Recherche plein texte (lieu, contact, organisation, groupe, setlist, paiement, remarques, date).
- Filtres : Tous / À venir / Passés / année, groupe (ou sans groupe), mode de paiement, avec / sans cachet ; total et moyenne des cachets du résultat.
- Les concerts sont les mêmes que ceux des fiches contacts et groupes (table `contact_events`, partie « 📅 Concerts » de la sauvegarde).
- Fiches (concert, membre) : boutons Supprimer / Annuler / Enregistrer sur une seule ligne (`formDialog` dans `Ui.kt`).

## Mises à jour automatiques

- À chaque push sur `main`, GitHub Actions (`.github/workflows/release.yml`) compile l'APK ; si la version est nouvelle, il le signe (secret `SIGNING_KEYSTORE_B64`) et publie une Release `vX.Y`.
- Sur le téléphone : Obtainium, source `https://github.com/Kringer/MusicManuApk`.
- La clé de signature est sur le PC dans `apk\signing\` (hors Git) : à garder précieusement.

## Agenda, cachets et relances (`Concerts.kt`, `AgendaActivity.kt`)

Un concert (table `contact_events`, base v8) : date, heure, lieu, contact (facultatif), setlist jouée, cachet
en euros, mode de paiement (main à la main, GUSO, facture, chèque, virement, chapeau, bénévole, autre),
remarques. La fiche contact affiche le cachet moyen et le total. « 📅 » ouvre l'agenda du téléphone
(Google Agenda) avec le concert pré-rempli. Relances : un contact est « 🔔 À relancer » à sa date de relance
programmée, ou après N mois (réglable, 6 par défaut) sans concert ni échange et sans concert prévu.
Les titres de la bibliothèque peuvent être notés de 1 à 5 étoiles (appréciation du public).

## Module Groupes (`BandsActivity`, `BandEditActivity`)

- Un groupe : nom, photo, logo (vignettes dans la liste), membres (nom, instrument, téléphone, boutons 📞/💬), remarques.
- Note en étoiles, statut ✅ Actif / ⛔ Inactif (motif ; grisé, en bas de liste, filtre), tarifs demandés (formules « libellé + montant », fourchette sur la ligne ; proposés pour le cachet d'un concert, appui long sur le champ cachet). DB v12.
- « ✉ Envoyer les infos du groupe » (`BandSend.kt`), depuis la fiche du groupe ou la fiche d'un contact (bouton 🎸 Infos groupe, destinataire pré-rempli) : choix du contenu (présentation, membres, téléphones, tarifs, derniers concerts, photo et logo) puis e-mail (pièces jointes), SMS ou autre application.
- Dans chaque concert, bouton « 🎸 Groupe(s) » : un ou plusieurs groupes par concert (`contact_events.band_ids`).
- La fiche du groupe liste ses concerts (nombre, total et moyenne des cachets) et permet d'en ajouter.
- Table `bands` (DB v10), images dans `files/bands/`. Partie « 🎸 Groupes » dans la sauvegarde, l'export partiel et le Bluetooth.

## Module Statistiques (`StatsActivity`)

- Filtres : année, groupe (ou « sans groupe »).
- Résumé (concerts joués / à venir, cachets encaissés, moyenne, plus gros cachet), par groupe, par lieu / organisateur,
  par année ou par mois, jours de la semaine, modes de paiement, titres les plus joués (via la setlist de chaque concert),
  répartition des contacts (actifs / inactifs, chances d'être programmé).

## Contacts : statut et chances

- « ⛔ Clôturer » un contact (lieu fermé, plus de concerts…) avec une raison : il reste visible mais grisé, barré, en bas de liste, sans relance.
- Badge « Sûr / Possible / Difficile / Jamais pris » choisi sur la fiche, affiché sur la ligne, filtre « Voir : » dans la liste.
- Colonnes `inactive`, `inactive_reason`, `chance` (DB v11), incluses dans la sauvegarde.

## Projecteur : paroles et image sur un 2e écran (`Projection.kt`, `ProjectionEditorActivity.kt`)

Brancher un projecteur ou une télé (HDMI via adaptateur USB-C, ou sans fil : Smart View, Miracast, Cast).
Pendant la lecture, la tablette garde la partition et le projecteur montre sa propre vue (API `Presentation`),
qui suit la pédale. Sans second écran, rien ne change.

- Lecteur → appui long → « 📽 Projecteur… » : écran détecté, ce que montre le projecteur
  (**Paroles + image**, Image seule, Page du PDF, Recopie de la tablette = comportement d'avant),
  image par défaut de tous les titres, et réglages du titre en cours.
- Bibliothèque ⋮ ou appui long dans une setlist → « 📽 Projection… » : image de fond du titre,
  et pour chaque page « Image à partir d'ici » (reste jusqu'à la prochaine page qui en change)
  et « Texte… » (texte lu dans le PDF par défaut, modifiable, ou aucun). Aperçu 16/9 de chaque page.
- Paroles en blanc avec contour noir, taille calculée pour remplir l'écran ; image recadrée et assombrie.
- Réglages rangés dans les préférences `settings` (clés `proj_*`) : inclus dans les sauvegardes.
- Pour tester sans projecteur : Options pour les développeurs → « Simuler des écrans secondaires ».

- (v9.6) « Page du PDF » : l'image de fond se voit à travers le papier (`SeeThrough.kt`), blanc ou noir selon le mode clair ou
  sombre ; sans image de fond, page entière comme avant. Sur l'écran en mode télé : image de la tablette, sinon le fond de sa
  Configuration, avec sa « Visibilité du fond ». « Recopie de la tablette » reste exacte.
- (v9.7) Page du PDF claire ou sombre pour le public, sans changer la tablette (`proj_theme`).
- (v9.3) Par page aussi : « ⏱ Durée… » (le texte monte doucement pendant ce temps puis s'arrête sur les dernières lignes ;
  tourner la page passe toujours à la suite) et « 🚫 Rien » (`secs` et `text` vide dans `proj_song_*`). « 📄 Importer les
  paroles… » lit un PDF ou un .txt (pages, ou lignes `---`), « ✎ Tout le texte… » édite toutes les pages d'un bloc.
  Deux pages côte à côte sur la tablette : les deux textes à la suite. Le défilement marche aussi sur un projecteur branché.

## Télé : un autre appareil pour le public, par le Wi-Fi (v9.3, `TvActivity.kt`, `Tv.kt`, `TvClient.kt`)

Les mêmes paroles sur un autre appareil Android (téléphone, boîtier en HDMI) où MusicManu est installé et mis en
**mode télé** (v9.4), sur le même Wi-Fi (celui de l'ESP32 convient : il ne fait que transmettre).
- Accueil → **📺 Télé** : activer l'envoi, chercher l'écran, voir s'il répond, démarrer ou écran noir, textes d'essai,
  « 🩺 Vérifier la liaison » (dit si l'appareil est absent, si l'app n'y est pas ouverte ou si le Wi-Fi bloque). Désactivé par défaut.
- Deux threads de priorité basse, séparés des lumières et de la lecture ; seule la dernière page compte.
- (v9.7) Conçu pour un Wi-Fi qui perd des paquets : la page part sur sa propre connexion sans attendre les images, sans réponse
  dans le délai habituel on recommence aussitôt, une image bloquée est coupée et reprend où elle en était, les 3 pages suivantes sont envoyées d'avance, et le Wi-Fi de la
  tablette reste éveillé pendant la lecture. « Vérifier la liaison » mesure 20 allers-retours. Essais : `BadLinkTest.kt`.
- Peu d'octets : texte compressé (gzip) envoyé une fois par page, images en WebP 1280 × 720 envoyées une seule fois,
  puis une question de quelques octets toutes les 5 s. Protocole décrit en tête de `TvClient.kt`.
- Clés `tv_on`, `tv_host`.

### Mode télé (v9.4, `ScreenMode.kt`, paquet `screen/`)

- Sur l'appareil relié à la télé : **📺 Télé** › « 🖥 Cet appareil est l'écran du public ». Retenu : l'app s'ouvre ensuite
  directement ainsi. Android TV : mode télé d'office au premier lancement. Retour : « ↩ Quitter le mode télé » à son accueil.
- **Show** (plein écran ; s'ouvre tout seul quand la tablette lance une setlist) et **Configuration** (fond derrière les
  paroles et sa transparence, photos, vidéos, logo avant et après). Tout se fait aussi à la télécommande.
- (v9.5) Sens de l'écran : paysage, portrait, les deux à l'envers, ou automatique (si l'appareil a un capteur). Dans la Configuration,
  pendant le Show (toucher ou OK, puis encore pour tourner) ou depuis la tablette (📺 Télé › « Tourner l'image », `POST /turn`).
  L'app tourne l'image elle-même (`TurnedFrame.kt`) : un boîtier qui ignore le sens demandé au système convient aussi.
- N'envoie rien : `Lights.enabled` et `Tv.enabled` sont faux dans ce mode.
- Réglages propres à l'appareil (`device`, `screen`, dossier `screen_media`) : hors des sauvegardes et des transferts.
- Réception : `screen/TvServer.kt` (HTTP 8765, recherche UDP 8766), ouverte seulement quand un écran du mode télé est affiché.

## Lumières : ambiances DMX par page (`Lights.kt`, `LightsActivity.kt`, `LightsEditorActivity.kt`, `RigEditorActivity.kt`)

La tablette envoie des ambiances (couleur, clignotement, flash, respiration, arc-en-ciel, chenillard) en **Art-Net**
(UDP, port 6454) par le Wi-Fi à un boîtier « Art-Net vers DMX », relié en câble DMX aux projecteurs LED.
Désactivé par défaut : sans réglage, l'app n'envoie rien.

- ⚙ Réglages → « 💡 Lumières » : activer l'envoi, adresse du boîtier (ou 255.255.255.255 = diffusion,
  ou « 🔍 Chercher le boîtier » par ArtPoll), univers, appareils (voir plus bas), intensité générale.
- Ambiances modifiables (couleur, blanc, intensité, effet, vitesse), essayées en direct sur les lumières.
- Bibliothèque ⋮ ou appui long dans une setlist → « 💡 Lumières » : ambiance du titre et, pour chaque page,
  « Ambiance à partir d'ici » (reste jusqu'à la prochaine page qui en change). Aussi depuis le lecteur (appui long).
- **Enchaînements** programmables : une suite d'ambiances avec une durée par étape, un fondu (0 à 5 s) et la boucle ;
  ils se choisissent partout comme une ambiance (titre, page, pastille). Clés `dmx_seqs`. Partout où l'on choisit une lumière
  (`Lights.chooseScene`), la fenêtre est rangée par onglets, et les ambiances par couleurs fixes puis avec effets.
- **Pastilles** dans le lecteur (en haut, en bas ou masquées, clé `dmx_dots`) : un appui lance l'ambiance ou l'enchaînement ;
  elle reste jusqu'à la prochaine page qui change d'ambiance. On coche la case devant chaque ambiance, scénario ou
  enchaînement dans l'écran Lumières ; celle du haut de la liste les coche ou décoche tous (confirmation si le choix est partiel).
  (v7.4) Chaque pastille porte son nom ; **appui long** = l'enregistrer « à partir de cette page » ; « 🎬 Programmer »
  (mode répétition, jamais gardé) : un simple appui l'enregistre sur la page. Un repère « 💡 … à partir d'ici » en bas à
  gauche signale les pages qui changent la lumière (appui long dessus : enlever ce changement).
  (v7.5) La rangée est **repliable** : poignée ≡ (glisser vers le bas pour l'ouvrir, vers le haut pour la fermer ;
  clé `dmx_bar_open`). Repère des pages en haut à gauche.
- **Lumières propres à une setlist** (clé `dmx_sl_<setlist>_<titre>`) : changées depuis une setlist, elles ne valent que pour elle et ne suivent
  plus la bibliothèque. (v11.5) Retirer le titre les oublie : remis dans la setlist, il reprend celles de la bibliothèque (`Store.addToSetlist`,
  `removeFromSetlist`). « Lumières du set » les signale par « ✎ propres à ce set » ; appui long sur le titre dans la setlist ›
  « ↺ Reprendre les lumières de la bibliothèque » pour y revenir sans le retirer.
- **🎛 Télécommande** (v12.0, `Remote.kt`, `RemoteActivity.kt`) : 4e onglet de l'écran Lumières, et « Télécommande » dans le menu lumières du lecteur.
  Une grille de boutons, chacun avec une ambiance, un scénario ou un enchaînement, un nom et un texte. Un appui allume, un autre revient à ce qui
  jouait avant ; ou « tant qu'on appuie » (flash). ⬛ Noir, 🌘 Fondu et intensité toujours en bas. « Modifier » : changer, ajouter, enlever, déplacer
  (appui long) ; « Modèle » : remettre ou compléter la télécommande proposée (16 boutons, `Remote.proposed`). « Plein écran » : l'écran reste
  allumé, 🔒 empêche d'en sortir (appui long). Ouverte depuis le lecteur, les paroles du public restent affichées ; au retour, la page reprend sa
  lumière. Clé `dmx_remote`, dans les sauvegardes avec les réglages. Un seul appareil à la fois doit envoyer aux lumières.
  (v12.1, `LightsZone.kt`) **Une partie de la scène** : Tout / Gauche / Droite au-dessus des boutons, ou l'endroit propre à un bouton (moitié, appareils
  choisis, gauche puis droite tout seul, au tempo du titre). La lumière se pose par-dessus celle qui joue (`Lights.Output.layers`), qui continue dessous.
  Moitiés d'après la place des appareils ; une barre au milieu se partage LED par LED. « Gros éclat » : plein feu qui se diffuse vers les bords en 1 s.
  Boutons rangés par couleur, par nom ou à la main (`dmx_remote_order`) ; ils rétrécissent pour tous tenir à l'écran.
  6 boutons de plus, ajoutés une fois à la télécommande existante (`dmx_remote_zones`).
  (v12.2, `LightsFx.kt`) **Effets** : 4e sorte de lumière (`dmx_effects`), posée par-dessus celle qui joue : gros éclat (0,2 à 10 s), flash, moitié, gauche puis
  droite. Sur un titre, une page (un effet bref part en y arrivant, les pages suivantes gardent la lumière d'avant : `Lights.lookFor`), une étape
  d'enchaînement, un appareil de scénario, un bouton du lecteur (flash : tant que le doigt appuie) ou de la télécommande (`dmx_remote_effects`).
  (v12.2) Pendant « Noir » ou « Fondu », le bouton qui reviendra au rallumage garde son contour, en pointillé.
  (v12.3) Un effet bref repart à chaque page qui le demande, même si la page d'avant a le même, et part avec sa page si on la supprime
  (`AmbiancePages.remapLights`). Après « ne rien changer » ou « 🤖 Auto », il rend bien la lumière d'avant. Un bouton de la télécommande rend l'effet
  de la page avec la lumière qu'il avait dessous. De retour au lecteur, la pastille choisie avant la télécommande ou les réglages revient.
- (v12.0) **Nouveaux modèles, surtout au son** (`LightsPack.kt`) : 6 scénarios, 6 enchaînements et les ambiances qu'ils utilisent, dont VU-mètres (chaque LED
  a son seuil), coups de batterie et vagues. Ajoutés une seule fois, sans ramener les anciens modèles supprimés (`dmx_pack2_*`).
- **👁 Démo lumières** (v11.4, `StageDemo.kt`) : appui long dans le lecteur › « 👁 Démo lumières ». Les projecteurs du montage (rangés de gauche à
  droite comme dans « Appareils ») s'affichent et jouent en temps réel ce que le boîtier reçoit ou recevrait : couleurs, effets, scénarios,
  enchaînements, fondus, Noir, intensité générale. Marche sans boîtier, et avec l'envoi désactivé (rien ne part, pastilles et boutons restent
  utilisables). Au choix : en bandeau au-dessus de la page, qui se réduit, ou derrière les paroles (clé locale `light_demo_behind`). Coupée au
  départ et à chaque redémarrage de l'app ; ✕ pour fermer. Le public ne la voit pas. Ce qu'elle ne sait pas montrer : le mode musique propre à
  un appareil (« auto », violet fixe). « Suit la musique » réagit au micro de la tablette, ou reste fixe s'il n'est pas autorisé.
  Les trames viennent de `Lights.Output.watcher`, juste avant l'envoi.
- **Boutons d'effet** (v7.5, clé `dmx_fx_<setlist>` ou `dmx_fx__lib`) : choisis par setlist (« ⚡ Effets » dans la rangée),
  toujours visibles en bas du lecteur. Appui : l'effet passe par-dessus ; réappui : retour à la lumière d'avant, ou à celle
  de la page si elle a changé entre-temps.
- **Lumières propres à une setlist** (v7.5, clé `dmx_sl_<setlist>_<titre>`) : modifiées depuis une setlist (lecteur ou
  « 💡 Lumières de ce titre »), elles ne valent que pour elle ; en sortant, une fenêtre propose « Appliquer à la bibliothèque ».
  Dupliquer une setlist garde ses lumières propres, ses boutons d'effet et les lumières de ses versions propres.
- **Appareils** (v7.2, `RigEditorActivity.kt`) : plusieurs appareils branchés à la suite sur le câble DMX (PAR LED, barre LED
  à segments, lettres / enseigne, autre), chacun avec ses canaux, son nombre de projecteurs ou segments, son adresse
  (automatique = juste après le précédent, ou fixe) et son univers. Éditeur visuel : on fait glisser les appareils,
  un trait les relie dans l'ordre du branchement (boîtier › module 1 › module 2…), « 🔗 Relier dans l'ordre » pour
  changer cet ordre, « 💡 Repérer » fait clignoter un appareil. Alerte si deux appareils ont des adresses qui se chevauchent.
  Clé `dmx_devices` ; sans elle, un seul appareil est repris des anciennes clés `dmx_address` / `dmx_layout` / `dmx_count`.
- **Scénarios** (clé `dmx_tabs`) : une ambiance par appareil (ex. PAR rouge, barre bleue qui clignote, lettres roses),
  composés sur le même dessin ; ils se choisissent partout comme une ambiance (titre, page, pastille, étape d'enchaînement).
  (v7.7) **LED par LED** : sur un appareil à plusieurs segments (barre, groupe de PAR, lettres), « Choisir LED par LED »
  donne une ambiance à chaque segment (sélection multiple) ; clés `<appareil>#<rang>` dans le scénario. Il faut que
  l'appareil soit dans un mode DMX où chaque segment a ses canaux.
- (v7.8) **Ambiance LED par LED** : « 🎨 LED par LED » dans une ambiance définit un motif de couleurs (une par LED, 0 = éteinte),
  répété le long de chaque appareil ; clé `pat` de l'ambiance. Les effets (clignotement, flash…) s'appliquent au motif.
- **Configurations enregistrées** (clé `dmx_profiles`) : boîtier + univers + appareils gardés sous un nom, à reprendre
  d'un appui (changement de salle ou de boîtier).
- (v9.1) **Enchaînements plus souples** : durée d'une étape en secondes, en tours d'effet (`laps`) ou « jusqu'à la fin »
  (`end`) ; arrivée par étape (`fadeIn` : d'un coup, fondu, ou passage lent sur toute l'étape). Lumière toute prête
  « 🤖 Auto » (`AUTO_ID`) pour une page ou une étape. Un appui sur la pastille d'un enchaînement en cours le relance.
- (v9.0) **Mode musique des appareils** (rôle de canal `auto`, valeur `autoval`) : profil **CLB2.4 en 7 canaux**.
  « 🤖 Auto » dans le lecteur (toutes les barres, ou une par une), effet « 🤖 Auto » par LED dans l'atelier,
  case dans une ambiance ; couleurs à 0 et canal auto à sa valeur. ⬛ Noir reprend toujours la main.
  (v11.6) « 🤖 Auto » est toujours proposé (en haut des ambiances, dans les listes de choix, bouton du lecteur) et explique quels appareils
  jouent seuls. Les autres continuent ce qui jouait (`Lights.AutoLook`) ; l'effet « 🤖 Auto » d'une LED sans mode musique respire. Si rien ne
  jouait et qu'aucun appareil n'a de mode musique : arc-en-ciel. Profil **CLB5 en 8 canaux** (canal 6 = mode musique de 228 à 255). Dans un
  fondu, le canal auto change d'un coup : une valeur entre deux lancerait un autre programme.
- (v11.7) **Versions propres à une setlist** : lumières, projection, tempo, style et pistes viennent de l'original tant que la version n'a rien
  à elle ; un réglage vidé s'écrit vide (et ne reprend pas l'original). `Store.freeze` les recopie avant de supprimer l'original ou d'en
  modifier les pages. Flashs : 40 images/s et `Lights.flashPart`, pour n'en perdre aucun. Deux pages côte à côte : une page qui change la
  lumière commence une nouvelle double page. Une sauvegarde signale les documents perdus sans échouer.
- (v8.9) Profil **Stairville CLB2.4 Compact LED PAR, mode 14 canaux** (intensité + 4 × RVB + strobo).
- **🌘 Fondu au noir** (`Lights.FADE_OUTS`, ids `off_1` / `off_2`) : tout baisse en 1 ou 2 s. Bouton « 🌘 Fondu » à côté de
  ⬛ Noir (appui long : durée, clé `dmx_fade_out`, 2 s au départ), et dans les listes de lumières d'un titre, d'une page ou
  d'une étape d'enchaînement. Une barre en mode musique prend la couleur des autres pour baisser avec elles.
- (v8.8) **Fondu entre ambiances** (`dmx_fade_ms`, réglage dans DMX ; boutons d'effet et Noir instantanés),
  **vitesse par LED** (`ledSpeed`, « ⏩ Vitesse » sur la sélection) et **📋 Modèles** de l'atelier (`WorkshopTemplates`,
  38 modèles : ballades, rock, solos, musique, finals, ambiances), dessinés sur tout le montage.
- (v10.4) **Lumières du set** (`SetLightsActivity`, `SetLights`), bouton dans chaque setlist : tous les titres avec leur lumière (« ? » s'ils
  n'en ont pas), leur style et leur tempo, à changer sur place ou à plusieurs, avec ↶. « Préremplir » donne une lumière à chaque titre d'après
  son style (clé `dmx_style_<titre>` : ballade, rock, blues, pop, solo, final ; choix dans `LightsPack.BY_STYLE`), jamais deux fois la même à la
  suite. Rien que pour la setlist ; en sortant, « Appliquer à la bibliothèque » au choix. Atelier › Réglages › « Utiliser sur un titre » : pose la
  création sur un titre (setlist ou bibliothèque) ou à partir d'une page.
- (v11.0) **Réglages de l'effet musique** dans l'atelier (onglet Effets, visibles avec « Musique »), LED par LED : **Sensibilité** (l'ancienne
  « Vitesse » : plus ou moins de lumière pour un même son), **Seuil** (les sons en dessous ne comptent pas), **Retombée** (temps pour s'éteindre
  après un coup) et niveau du micro en direct, même sans lumières. Enregistrés avec l'ambiance (`mic`, `ledmic` = [seuil, retombée]) ;
  absents, l'effet est celui d'avant.
- (v10.4) **Atelier : ↶ ↷ et onglet « Outils »** (`WorkshopTools`) : copier / coller des LED d'un appareil à l'autre, miroir gauche-droite,
  dégradé entre deux couleurs (LED choisies, sinon tout le montage), variantes (autre couleur, plus doux, plus vif, plus lent, plus rapide) qui
  font une nouvelle création sans toucher à l'originale. L'historique (60 étapes) est oublié en fermant l'écran.
- (v10.3) **Lumières enregistrées dans l'atelier** : onglet « Ambiances » de l'atelier, pour qu'un appareil ou quelques LED jouent une
  ambiance, un scénario (le rôle que l'appareil y tient) ou un enchaînement, sans toucher aux autres. Un appui sur le nom d'un appareil
  choisit toutes ses LED. Une création avec de telles LED est un scénario avec un dessin (`Scenario.base`), dont les parties peuvent être
  n'importe quelle lumière ; sinon c'est une ambiance, comme avant. « Ouvrir » montre d'abord les créations de l'atelier. Le dessin en
  cours survit à la fermeture de l'app (préférences `atelier`, hors sauvegardes).
- (v10.2) **Scénarios et enchaînements tout prêts** (`LightsPack`) : 12 scénarios et 13 enchaînements ajoutés une seule fois aux listes
  (clés `dmx_pack_tabs`, `dmx_pack_seqs`), avec les ambiances qu'ils utilisent, sans pastille. Les scénarios sont composés pour les
  appareils configurés ; « Remettre les modèles » rajoute ceux supprimés et adapte les scénarios à un nouveau montage.
- (v10.1) **Barre des lumières du lecteur en onglets**, comme l'écran des lumières : Ambiances (couleurs fixes, plusieurs couleurs,
  avec effets, rangées par couleur proche), Scénarios, Enchaînements (`Lights.dotTabs`, `ViewerActivity.buildDots`). « Programmer »,
  « Effets » et « Éteint » restent visibles au-dessus. L'onglet ouvert est gardé pendant la lecture.
- (v10.0) Ambiances en grille (2 par ligne au téléphone, 3 ou plus sur tablette), rangées par couleur proche (`Lights.byColor`) :
  couleurs fixes, plusieurs couleurs, puis avec effets. Toucher la couleur essaie l'ambiance, toucher le nom l'ouvre.
  Les trois listes sont dans un cadre relié à leur onglet (`FolderTabs`).
- (v9.8) Éclairage : carte « Envoi activé », Ambiances / Scénarios / Enchaînements en onglets, menu ⋮ par ligne, aide « ? » en haut à
  droite. Atelier : onglets Couleurs / Effets / Réglages, appareils dessinés avec leur nombre de LED (`FixtureArt`), rangés en lignes
  si leurs places se chevauchent ; le dessin en cours est gardé en changeant d'écran.
- (v8.7) Atelier : les LED à l'écran s'animent comme les vraies (`Lights.ledState`), sélection en anneau bleu détaché
  (visible sur une LED blanche), nom de l'effet écrit sous chaque LED.
- (v8.6) **Un effet par LED** (`ledFx`) : dans l'atelier, « ✨ Effet… » donne à chaque LED le sien (clignote, flash,
  respiration, arc-en-ciel, chenillard entre les LED « chenillard », musique, fixe), avec un repère sur la LED.
- (v8.5) **🎨 Atelier** (3e onglet d'Éclairage, `WorkshopView`) : tout le matériel dessiné LED par LED, appareils à placer
  en glissant leur nom ; LED choisies d'un appui ou au pinceau ; couleur, « ⚡ Animer » / « Fixe », effet ; essai en direct ;
  enregistré comme ambiance « à la suite » (et réouvrable pour la retoucher).
- (v8.4) **Motif « à la suite »** (`chain`) : le LED par LED continue d'un appareil au suivant (barre de 6 puis 2 PAR = 8 LED).
  **🥁 Tempo par titre** (`dmx_bpm_<id>`, BPM ou tap ; aussi par le menu ⋮ de la bibliothèque et l'appui long d'une setlist) : clignotement, flash, respiration et chenillard calés sur le temps.
  **⬛ Noir** toujours visible en bas du lecteur (réappui = retour à la lumière d'avant). Il a sa place à gauche, hors du
  défilement des effets, et devient « 💡 Rallumer ». Il rend l'effet, le mode musique des barres et l'enchaînement (là où il
  en serait) qu'il a coupés ; page tournée entre-temps : la lumière de la nouvelle page. « Éteint » dans la barre fait pareil.
- (v8.3) **⏱ Durées du clignotement** : temps allumé / éteint en millisecondes pour le clignotement et le flash
  (`on_ms` / `off_ms`), sinon d'après la vitesse comme avant.
- (v8.2) **🎵 Suit la musique** : effet d'ambiance réglé par le micro de la tablette (`Sound`, gain automatique, rien
  n'est enregistré). Avec le motif LED par LED, « 🎵 Musique » ne l'applique qu'aux LED choisies ; « Vitesse » = sensibilité.
- (v8.1) **Effet LED par LED** dans une ambiance à motif (`still`) : « ⚡ Effet » / « Fixe » sur les LED choisies ; seules
  les LED ⚡ suivent l'effet (ex. 2 rouges fixes, 2 blanches qui clignotent, 2 rouges fixes).
- (v8.0) **Canaux généraux d'un appareil** (`head` / `tail`) : canaux qui valent pour tout l'appareil, avant et après les
  segments (ex. Stairville CLB5 6P RGB WW en 26 canaux : intensité + 6 × R V B Blanc + strobo). L'intensité générale est
  mise à fond et la couleur de chaque segment dosée directement ; le strobo à 0. Profils complets prêts à choisir
  (`DEVICE_PROFILES`) dans « Canaux » d'un appareil, ou réglage canal par canal (« Canaux généraux »).
- (v7.9) Onglets en haut de l'écran Éclairage : « 🎛 DMX » (réglages) et « 🌐 Statut du boîtier » qui affiche dans l'app la page web
  du boîtier (ex. ESP32 sur http://192.168.4.1, adresse saisie dans les réglages). HTTP autorisé (`usesCleartextTraffic`) ;
  tant que l'onglet est ouvert, l'app passe par le Wi-Fi (`bindProcessToNetwork`) pour ne pas partir en 4G.
- Ambiance par défaut des titres : « Ne rien changer » (garde celle du titre précédent), « Éteint » ou une ambiance.
- Les effets sont calculés par l'app (≈ 30 envois/s) ; ambiance fixe renvoyée chaque seconde.
- Réglages dans les préférences `settings` (clés `dmx_*`) : inclus dans les sauvegardes.

## Sauvegarde (⚙ Réglages / sauvegarde)

- « 💾 Tout sauvegarder » : un seul fichier `.zip` avec tous les documents, les setlists (et leur ordre),
  les tags, les contacts, les concerts, les groupes (photos et logos compris), les fonds d'écran importés et tous les réglages,
  dont l'éclairage (boîtier, configurations, appareils, ambiances, scénarios, enchaînements, lumières et tempo des titres,
  lumières et boutons propres à une setlist) et la projection (`Backup.kt`). « Exporter une partie… » : au choix.
  Après l'export, le fichier est relu et comparé à l'application (« Sauvegarde créée et vérifiée »).
- « Restaurer » : sur un autre appareil, « Tout remplacer » (identique à la sauvegarde)
  ou « Fusionner » (ajoute ; les éléments de même identifiant sont mis à jour).
  Fusion des réglages (`SettingsMerge.kt`) : ambiances, scénarios, enchaînements, effets, configurations et boutons de télécommande sont réunis ; le montage
  (boîtier et appareils) reçu devient actif et celui d'avant est gardé dans les configurations enregistrées.
  Bibliothèque exportée seule : les lumières et la projection des titres partent avec (`song_settings` dans `data.json`).
  Le texte des PDF pour la recherche est relu automatiquement après l'import.
  Après l'import, l'application est comparée à la sauvegarde et le résultat est affiché.
  Les filtres temporaires (Tous/PDF/Images, filtre de tags, texte recherché) ne sont pas sauvegardés.
- « Envoyer en Bluetooth » / « Recevoir en Bluetooth » (`BtTransfer.kt`) : la même sauvegarde passe directement
  d'un appareil à l'autre (Bluetooth classique RFCOMM, sans Internet), avec avancement, débit et temps restant,
  contrôle CRC32, puis le même choix « Tout remplacer / Fusionner » et la même vérification que l'import par fichier.
  Les appareils doivent être associés une fois dans les paramètres Bluetooth d'Android.
  Autorisation demandée : « Appareils à proximité » (Android 12+) ; Bluetooth simple avant Android 12.

## Réglages (⚙ sur l'accueil)

Choix du fond d'écran : logos par défaut (un par écran), aucun, un des logos fournis ou une
image importée depuis la tablette. Taille (petit en bas, grand au centre, plein écran) et intensité.

## Apparence

- (v10.0) L'accueil se resserre tout seul pour tenir en hauteur sur l'écran (`HomeActivity.fits`). Chaque module reprend en haut
  l'icône et la couleur de sa brique (`Module`).
- (v9.9) **Même design partout** : setlists, bibliothèque, contacts, concerts, groupes, statistiques, télé, réglages, éditeurs et
  fenêtres. Fiches et réglages rangés en cadres (`sectionTitle` + `intoPanels`), interrupteurs (`switchRow`), actions en icônes dans
  la barre de titre. Les symboles écrits dans les textes (📚, 🗑, ▶…) sont dessinés avec les icônes de l'application (`Glyphs`) ;
  ceux que l'on choisit pour ses tags restent tels quels.
- (v9.8) **Design en briques** (`Design.kt`) : accueil avec une brique par module (icône, texte, chiffres du moment), statistiques
  en bas ; il tient sur un écran de téléphone sans défiler (`DesignTest`). Icônes : Material Design Icons (Apache 2.0).
- (v9.8) **Barre du bas** (`BottomNav`) : Accueil, Lumières, Setlists, Concerts, Plus, dans tous les modules ; jamais pendant la
  lecture. Elle remplace le module ouvert (« retour » ne repasse pas par tous) et s'efface quand le clavier est ouvert.

Design sombre et rouge d'après la maquette (cartes arrondies, boutons rouges, icônes PDF / image
et calendrier dessinées en code), icône d'application fournie par Manu. Thème sombre, logos des groupes (The Poultries, Headless Cross) en filigrane très léger en bas de chaque écran (`res/drawable-nodpi/logo_*.png`).

## Compiler

Ouvrir le dossier dans Android Studio (Gradle 8.10, AGP 8.7, Kotlin 2.0), puis
*Build > Build APK(s)*. Ou en ligne de commande : `gradlew assembleDebug`.

## Code

| Fichier | Rôle |
|---|---|
| `Store.kt` | Base SQLite + fichiers PDF |
| `MainActivity.kt` | Liste des setlists |
| `LibraryActivity.kt` | Bibliothèque et import |
| `SetlistActivity.kt` | Édition d'une setlist, glisser-déposer, export |
| `DragListView.kt` | Liste réordonnable au doigt |
| `ViewerActivity.kt` | Lecteur plein écran + pédale + menu de navigation |
| `PdfExport.kt` | Fusion en un seul PDF |
| `TextIndex.kt` | Lecture et indexation du texte des PDF |
| `Backgrounds.kt` / `SettingsActivity.kt` | Fonds d'écran personnalisables |
| `PageEditorActivity.kt` / `DragGridView.kt` | Éditeur de pages d'un PDF |
| `Tags.kt` | Création et attribution des tags |
| `Docs.kt` | Types de documents, chargement des images |

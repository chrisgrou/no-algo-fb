# PROJECT_CONTENT.md — FB Feed Wrapper (Android)

## Στόχος
Android εφαρμογή που λειτουργεί σαν wrapper για το m.facebook.com, με σκοπό:
- Αποφυγή του tracking της επίσημης Facebook εφαρμογής (personal use)
- Φιλτράρισμα feed ώστε να εμφανίζονται μόνο posts από σελίδες/χρήστες σε λίστα που ορίζει ο χρήστης
- Διατήρηση scroll position / αποφυγή συχνού reload σε app switching
- Δυνατότητα σχολιασμού σε posts (κανονική λειτουργία μέσω WebView)
- Δυνατότητα αποθήκευσης media (εικόνες/βίντεο) τοπικά

## Αρχιτεκτονική
- **Πλατφόρμα:** Native Android, Kotlin
- **Πυρήνας:** WebView που φορτώνει m.facebook.com
- **Min SDK:** ~26 (Android 8.0), χωρίς ιδιαίτερο περιορισμό — γενικός στόχος συμβατότητας
- **Session:** Persistent cookies μέσω CookieManager (όχι clear on close) — ώστε να μη χρειάζεται login κάθε φορά

## Feature 1: Φιλτράρισμα Feed
- Injected JavaScript (MutationObserver) παρακολουθεί το DOM του feed
- Κάθε post ελέγχεται ως προς τον author/σελίδα προέλευσης
- Αν ο author δεν βρίσκεται στη λίστα "επιτρεπόμενων σελίδων", το post αποκρύπτεται πλήρως (collapse, όχι απλό visibility:hidden — να μην αφήνει κενό)
- Η λίστα είναι **βάσει ονομάτων σελίδων** (display name matching στο DOM)
- Ο χρήστης μπορεί να προσθέτει/αφαιρεί ονόματα μέσω native settings UI εντός της εφαρμογής
- Λίστα αποθηκεύεται τοπικά (SharedPreferences ή DataStore/SQLite — να αποφασιστεί στο coding stage)
- **Ρίσκο συντήρησης:** Το DOM/class names του Facebook αλλάζουν συχνά· το JS matching θα χρειάζεται περιοδική προσαρμογή

## Feature 2: Διατήρηση Scroll Position
- Πρόβλημα: Android σκοτώνει το process σε background/app switching, χάνοντας scroll θέση, WebView κάνει reload
- Λύση:
  - Injected JS καταγράφει `window.scrollY` περιοδικά (interval ή on-scroll) → αποθηκεύεται native-side
  - Σε resume: μόλις φορτώσει η σελίδα, JS κάνει scroll στην αποθηκευμένη θέση
  - `WebView.saveState()`/`restoreState()` σε `onSaveInstanceState` για navigation history
  - Σωστό lifecycle handling (launchMode, αποφυγή περιττών Activity recreations) για μείωση συχνότητας process kill
  - Δεν υπάρχει 100% εγγύηση (OS-level περιορισμός), αλλά μειώνεται δραστικά η συχνότητα

## Feature 3: Σχόλια
- Λειτουργεί κανονικά μέσω WebView (standard interaction με τη σελίδα) — δεν μπλοκάρεται από filtering JS

## Feature 4: Αποθήκευση Media
- `setDownloadListener` στο WebView για downloads
- Long-press context menu override για εικόνες/βίντεο
- Αποθήκευση στη Gallery μέσω MediaStore API

## Feature 5: Auto-sync Groups (optional/μελλοντικό)
- Injected JS διαβάζει τη λίστα "Your groups" από facebook.com/groups/ (ή m.facebook.com αντίστοιχο)
- Χρειάζεται auto-scroll μέχρι το τέλος της λίστας πριν το parsing (lazy-load/infinite scroll)
- Τα ονόματα groups προστίθενται αυτόματα στη λίστα επιτρεπόμενων πηγών (μαζί με χειροκίνητες σελίδες)
- Trigger: on-demand μέσω κουμπιού "Sync groups" στο settings UI (όχι σε κάθε άνοιγμα app)
- Ξεχωριστό DOM parsing logic από αυτό του feed/σελίδων· πιθανή ασυμφωνία σε format ονόματος μεταξύ λίστας groups και εμφάνισης post στο feed — θα χρειαστεί προσαρμογή/testing

## Feature 6: Εμφάνιση (dress.js)
- Μία ορατή σελίδα του Facebook, με δικά μας χρώματα και μια δική μας μπάρα (★ / f, αναζήτηση, ειδοποιήσεις, ρυθμίσεις) πάνω της. Κλείνει από Ρυθμίσεις → Εμφάνιση.
- Το script αλλάζει μόνο την όψη: δεν πατάει, δεν γράφει, δεν ζητάει τίποτα από το Facebook. Ό,τι γίνεται στη σελίδα, γίνεται με το χέρι του χρήστη.
- Όχι κρυφές σελίδες και όχι σχόλια ή αντιδράσεις γραμμένα από κώδικα: το SaneBook Next, που τα έκανε, σταμάτησε όταν ο λογαριασμός πέρασε από έλεγχο ασφαλείας του Facebook.
- Η σάρωση πηγών διαβάζει τη λίστα ενώ την κυλάει ο χρήστης.
- Όταν το φίλτρο αφήνει λίγα posts, το feed ζητάει κι άλλα ως συνέχεια της κύλισης του χρήστη, και σταματάει μετά από 10 φουρνιές χωρίς άγγιγμα.
- Οι ειδοποιήσεις ανοίγουν σε popup πάνω από το feed. Ό,τι ανοίγει από εκεί πιάνει όλη την οθόνη και το «πίσω» γυρίζει στο feed, όχι στη λίστα. Από την αναζήτηση, το «πίσω» γυρίζει στα αποτελέσματα.
- Το «Κορυφή» είναι χαμηλά στη μέση, μόνο όσο φαίνεται το feed και ανεβαίνεις. Φεύγει με κάθε άγγιγμα που δεν είναι κύλιση, και όσο γράφεις.
- Για αργότερα: στα αποτελέσματα της αναζήτησης φαίνονται δύο μπάρες, η δική μας και του Facebook. Να μείνει μία.
- Για αργότερα: προεπιλογή «All comments» ή «Newest» στα σχόλια, με διακόπτη. Χρειάζονται dumps από την κινητή σελίδα.
- Τα κουμπιά προηγούμενο/επόμενο post αφαιρέθηκαν. Ιδέα για αργότερα: ένα post ανά οθόνη με swipe, χωρίς κουμπιά.
- Στο τέλος του feed φαίνεται ένα spinner όσο ζητιούνται κι άλλα posts, ποτέ κείμενο.
- Οι γραμμές μετά το τελευταίο post είναι ο φορτωτής του Facebook: φέρνει τα επόμενα όταν φανεί στην οθόνη. Δεν κρύβεται ποτέ, εκτός αν περάσουν 10 φουρνιές χωρίς άγγιγμα.
- Για να μην περιμένει όποιος διαβάζει, ο φορτωτής ζωγραφίζεται αόρατος στη μέση της οθόνης (`placeEarly`) όταν μένουν λιγότερες από 6 οθόνες, και γυρίζει στη θέση του πριν φανεί εκεί. Η διάταξη της σελίδας δεν αλλάζει.
- Πραγματικοί χρόνοι από συσκευή: το κανονικό feed στέλνει μια φουρνιά περίπου κάθε δευτερόλεπτο, με 1 έως 7 posts, και στα πρώτα 9 δεν υπήρχε κανένα από τις πηγές. Το dump έχει πια «LOADING LOG»: αν μετά το «loader drawn early» έρχονται posts χωρίς «loader reached» ανάμεσα, το νωρίτερο ζήτημα πιάνει. Επιβεβαιώθηκε στην 177: πιάνει. Οι απαντήσεις έρχονται συνήθως σε 0,5 έως 4 δευτ., μία όμως σε 15, γι' αυτό το απόθεμα έγινε 6 οθόνες.
- Χρονολογικό feed: το «Feeds» στο μενού του Facebook (≡). Δεν έχει δική του διεύθυνση (το `?filter=all&sk=h_chr` αγνοείται στην κινητή), οπότε το ανοίγει ο χρήστης. Η μπάρα έχει ★ (αρχική, οι πηγές μου), 🕒 (Feeds, οι πηγές μου) και f (όλα). Το 🕒 φορτώνει το μενού του Facebook με τη διεύθυνσή του (`/bookmarks/`, επιβεβαιώθηκε στην 177) και πατάει εκεί το κουμπί «Feeds», που δεν έχει σύνδεσμο· μόνο όταν το ζητήσει ο χρήστης, και αν δεν πιάσει σε 12 δευτ. το πατάει ο ίδιος. Από το Feeds γυρίζουν στην αρχική το ★, το f και το πίσω του κινητού. Εκεί η μπάρα δεν κρύβεται, γιατί θα έβγαινε στη θέση της ο τίτλος του Facebook. Η μπάρα, το ★ και το φίλτρο δουλεύουν και εκεί· τα posts ομάδων γράφονται «Άτομο ► Ομάδα».
- Νέα έκδοση στο `latest` βγαίνει μόνο με commit που γράφει `[release]`.

## Γνωστοί Περιορισμοί / Ρίσκα
- Ενδεχόμενη παραβίαση Terms of Service του Facebook (scraping/DOM manipulation εκτός επίσημου API) — ρίσκο μπλοκαρίσματος λογαριασμού
- Όχι για δημοσίευση σε Play Store — αποκλειστικά personal use / sideload
- DOM instability: το Facebook αλλάζει layout/classes συχνά, θα χρειάζονται fixes

## Αποφάσεις μέχρι στιγμής
| Θέμα | Απόφαση |
|---|---|
| WebView target | m.facebook.com (mobile) |
| Φιλτράρισμα | Λίστα ονομάτων σελίδων, add/remove από χρήστη |
| Session | Persistent cookies |
| Hide method | Πλήρης απόκρυψη (collapse) |
| Min SDK | ~26, χωρίς αυστηρό περιορισμό |
| Scroll persistence | Ναι, απαιτείται |
| Comments | Ναι, native μέσω WebView |
| Media save | Ναι, μέσω MediaStore |
| Auto-sync groups | Ναι, ως Feature 5 (optional/μελλοντικό) |

## Επόμενα Βήματα (στο Claude Code)
1. Αρχικό project scaffold (Kotlin, single Activity + WebView)
2. Injected JS για filtering (MutationObserver + author detection)
3. Settings UI για τη λίστα σελίδων
4. Scroll position persistence mechanism
5. Media download handling
6. Testing σε πραγματικές συνθήκες (DOM selectors θα χρειαστούν επαλήθευση, καθώς το πραγματικό HTML του m.facebook.com δεν είναι διαθέσιμο εκ των προτέρων)

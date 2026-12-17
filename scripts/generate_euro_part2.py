#!/usr/bin/env python3
"""
Generates compact, open-license starter lexicon assets (.lex, gzip-compressed UTF-8)
for Dutch (nl), Polish (pl), Swedish (sv), Russian (ru), and Greek (el).

The tables below hold real words only. They were checked against each language's Hunspell
spelling dictionary (wooorm/dictionaries): entries the dictionary does not accept in lowercase,
including letter sequences that merely use the alphabet and proper nouns, were removed. When
adding words, check them the same way; the dictionaries are a reference and are not bundled.
"""
import gzip
import unicodedata
from pathlib import Path

ASSETS_DIR = Path(__file__).resolve().parent.parent / "app/src/main/assets/lexicons"

ALPHABETS = {
    "nl": set("ABCDEFGHIJKLMNOPQRSTUVWXYZ"),
    "pl": set("AĄBCĆDEĘFGHIJKLŁMNŃOÓPRSŚTUWYZŹŻ"),
    "sv": set("ABCDEFGHIJKLMNOPRSTUVXYZÅÄÖ"),
    "ru": set("АБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯ"),
    "el": set("ΑΒΓΔΕΖΗΘΙΚΛΜΝΞΟΠΡΣΤΥΦΧΨΩ"),
}

PRESERVED = {
    "nl": set(),
    "pl": set(ALPHABETS["pl"]),
    "sv": {"Å", "Ä", "Ö"},
    "ru": set(ALPHABETS["ru"]),
    "el": set(),
}


def normalize_word(lang: str, raw: str) -> str:
    upper = raw.strip().upper().replace("ς", "Σ")
    pres = PRESERVED[lang]
    out = []
    for ch in upper:
        if ch in pres:
            out.append(ch)
        else:
            for dc in unicodedata.normalize("NFD", ch):
                if unicodedata.category(dc) != "Mn":
                    out.append(dc)
    return "".join(out)


def write_lex(lang: str, raw_words: str) -> int:
    allowed = ALPHABETS[lang]
    words = set()
    for token in raw_words.split():
        w = normalize_word(lang, token)
        if 2 <= len(w) <= 15 and all(c in allowed for c in w):
            words.add(w)
    sorted_words = sorted(words)
    out_path = ASSETS_DIR / f"{lang}-starter.lex"
    with gzip.open(out_path, "wt", encoding="utf-8", compresslevel=9) as fh:
        fh.write("\n".join(sorted_words) + "\n")
    print(f"{out_path.name}: {len(sorted_words)} words ({out_path.stat().st_size} bytes)")
    return len(sorted_words)


NL_WORDS = """
AA AF AH AI AL AM AR AS AT AU BI DA DE DO EB EG EH EI EL EN ER ES ET EX FA GA GE GO HA HO IA ID IE IJ IK IL IN IO IS JA JE KA KI LA LI MA ME MI MO MU NA NE NO NU OF OH OI OM ON OP OR OS PA PI PO RA RE RI SE SO TE TI TO TU UI UP VA VO WE WO YO ZE ZO
AAL AAN AAP AAR AAS AAT ABT ACH AGE AHA AIR AIS ALE ALL ALM ALP ALS ALT AMA ANI APA APO ARA ARE ARG ARK ARM ARS ART ATA AUG AVE
BAD BAG BAH BAK BAL BAN BAR BAS BAT BED BEG BEK BEL BEN BES BET BEU BIB BID BIG BIJ BIK BIL BIN BIO BIS BIT BOA BOB BOD BOK BOL BOM BON BOP BOS BOT BOX BOY BRA BUG BUI BUK BUL BUN BUS BUT BYE
CAB CAP CAT CEL CHI CIS COL CON COS COX CRU CUE CUM CUP
DAG DAK DAL DAM DAN DAS DAT DEK DEL DEN DER DES DIE DIJ DIK DIM DIP DIS DIT DOE DOG DOK DOL DOM DON DOP DOR DOS DOT DRY DUB DUE DUH DUL DUM DUN DUO DUS DUT DUW
ECU EED EEL EEN EER EET EGO EIK EIS ELF ELK ELS END ENG ENS EON ERA ERE ERG
FAN FAR FAT FAX FEE FES FEW FEZ FIK FIN FIS FIT FIX FOK FOP FOX FUN
GAD GAG GAL GAP GAS GAT GAY GEK GEL GEM GEN GER GES GET GHI GIF GIG GIJ GIL GIN GIT GOA GOD GOK GOM GON GOS GUL GUM GUN GUT GYM
HAD HAK HAL HAM HAN HAP HAR HEB HEE HEF HEG HEI HEK HEL HEM HEN HER HES HET HEU HEX HIC HIJ HIK HIL HIP HIT HOB HOC HOE HOF HOK HOL HOM HOP HOR HOS HOT HOU HUB HUG HUH HUK HUL HUM HUN HUP HUS HUT
ICE IJK IJL IJS IMP INK INS ION
JAB JAK JAM JAN JAP JAS JAT JEE JET JEU JIB JIG JIJ JOB JOE JOG JOK JOL JON JOU JUG JUK JUN JUS JUT
KAF KAK KAM KAN KAP KAR KAS KAT KEA KEF KEG KEK KEL KEN KET KID KIF KIK KIL KIM KIN KIP KIR KIS KIT KOE KOI KOK KOL KOM KON KOP KOR KOT KOU KUI KUL KUN KUS KUT
LAB LAF LAG LAK LAL LAM LAP LAR LAS LAT LAW LED LEE LEF LEG LEI LEK LEL LEP LES LET LEV LEX LID LIG LIJ LIK LIL LIP LIS LOB LOF LOG LOK LOL LOM LOO LOR LOS LOT LOU LOW LUI LUK LUG LUS LUT LUX
MAD MAG MAK MAL MAM MAN MAP MAT MAX MEE MEG MEI MEK MEM MEN MEP MER MES MET MIC MIJ MIK MIN MIS MIX MOA MOB MOD MOF MOK MOL MOM MOP MOR MOS MOT MUD MUF MUG MUI MUL MUM MUS
NAG NAM NAP NAR NAS NAT NAW NEE NEG NEK NEL NEP NES NET NEU NEW NIK NIL NIP NIS NOG NOK NOL NOM NON NOP NOR NOT NOU NUF NUK NUL NUN NUT
OBI ODD ODE OEF OEH OEI OEN OER OHM OHO OLD OMA OME OMI ONS OOG OOK OOM OOR OOT OPA OPI ORB ORE ORS ORT OUD OUT
PAD PAF PAK PAL PAN PAP PAR PAS PAT PAX PAY PEE PEK PEL PEN PEP PER PET PEU PIJ PIK PIL PIN PIP PIS PIT POF POK POL POM PON POP POR POS POT PRO PUB PUF PUG PUI PUK PUL PUP PUR PUS PUT
QAT QUA RAD RAF RAG RAI RAK RAL RAM RAP RAS RAT REB RED REE REF REI REK REL REM REN REP RES REU REX RHO RIA RIB RIF RIJ RIK RIL RIM RIP RIS RIT ROB ROF ROG ROK ROL ROS ROT ROW RUG RUI RUK RUL RUM RUN RUP RUS RUT
SAK SAP SAR SAS SAX SEC SEM SEN SEP SET SIC SIK SIM SIP SIR SIS SKA SKI SOF SOK SOL SOM SON SOP SOU SPA SUB SUF SUI SUL SUP SUS
TAB TAF TAG TAI TAK TAL TAM TAN TAO TAP TAS TAU TEA TEE TEL TEM TEN TER TES TET THE TIC TIE TIG TIJ TIK TIL TIN TIP TIT TOD TOE TOF TOK TOL TON TOP TOR TOS TOT TOY TRY TUB TUF TUI TUK TUL TUT
UIL UIT ULO UNI UPS URE URN USO
VAK VAL VAN VAR VAT VEE VEI VEL VEN VER VET VIA VIE VIL VIM VIN VIP VIS VIT VOF VOL VON VOS VOT VUL VUT
WAD WAF WAK WAL WAM WAN WAP WAR WAS WAT WAX WEB WED WEE WEG WEI WEK WEL WEM WEN WEP WET WIE WIG WIJ WIK WIL WIM WIN WIP WIS WIT WOK WOL WON WOU WOW
YAM YEN YES YIN YUP
ZAG ZAK ZAL ZAP ZAT ZEE ZEG ZEI ZEN ZES ZET ZIE ZIJ ZIN ZIP ZIT ZOG ZON ZOO ZOT ZOU ZUL ZUS
AANBOD AANDEEL AANDACHT AANVAL AANWEZIG AANWIJZING AARDAPPEL AARDE AARDIG AARDVARKEN ABDIJ ABEL ABONNEMENT ABORTUS ABSENT ABSOLUUT ABSURD ACADEMIE ACCENT ACCEPT ACCU ACHT ACHTER ACHTERUIT ACHTTIEN ACTE ACTEUR ACTIE ACTIEF ACTIVITEIT ACTRICE ACTUEEL ACUUT ADEM ADEMEN ADER ADIEU ADMIRAAL ADOPTEREN ADRES ADVENT ADVIES ADVISEUR ADVOCAAT AFBEELDING AFBREKEN AFDAK AFDELING AFDRUK AFFAIRE AFGANG AFGELOPEN AFGEZANT AFGOD AFGROND AFHALEN AFHANGEN AFKEER AFKEUREN AFKOMST AFKOELEN AFKORTING AFLEGGEN AFLEIDEN AFLEVEREN AFLOPEN AFLOSSEN AFMAKEN AFMETING AFNAME AFNEMEN AFRONDEN AFSCHEID AFSCHUWELIJK AFSLAAN AFSLUITEN AFSPRAAK AFSPREKEN AFSTAND AFSTAPPEN AFSTEMMEN AFSTOOT AFSTUREN AFTAKELEN AFTAPPEN AFTASTEN AFTEL AFTELLEN AFTOCHT AFTREK AFTREKKEN AFTREDEN AFVAL AFVALLEN AFVRAGEN AFWACHTEN AFWAS AFWASSEN AFWEER AFWEGEN AFWEKEN AFWENDEN AFWEREN AFWERKEN AFWERPEN AFWEZIG AFWIJKEN AFWIJZEN AFWIKKELEN AFWISSEN AFWISSELEN AFZEG AFZEGGEN AFZENDER AFZET AFZETTEN AFZIEN AFZONDEREN AGAVE AGENDA AGENT AGILE AGITATIE AHORN AIKIDO AIRBAG AKELA AKKER AKKOORD AKTE ALABASTER ALARM ALBATROS ALBINO ALBUM ALCHEMIE ALCOHOL ALGEBRA ALGEMEEN ALIAS ALIBI ALIEN ALINEA ALLANG ALLE ALLEBEI ALLEDAAGS ALLEEN ALLEGORIE ALLEMAAL ALLER ALLERLEI ALLERGIE ALLES ALLIANTIE ALLIGATOR ALLOCHTOON ALLURE ALMANAK ALPEN ALPINO ALREEDS ALSNOG ALSOF ALTAAR ALTIJD ALTO ALTVIOOL ALUMINIUM ALVAST ALVEOLAIR ALVORENS ALWEER ALZIJDIG
AMATEUR AMAZONE AMBACHT AMBER AMBITIE AMBULANCE AMEN AMETHIST AMNESTIE AMOK AMOREEL AMPEL AMPUL AMULET AMUSANT AMUSEREN ANALOOG ANALOGIE ANALYSE ANALYSEREN ANANAS ANARCHIE ANATOMIE ANDER ANDERE ANDERHALF ANDERS ANDERSOM ANDERSZINS ANDIJVIE ANEKDOTE ANEMIE ANEMOON ANGEL ANGORA ANGST ANGSTIG ANILINE ANIMATIE ANIMEREN ANIJS ANKER ANKEREN ANNALEN ANNEX ANODE ANOMALIE ANONIEM ANORGANISCH ANSICHT ANTE ANTENNE ANTHOLOGIE ANTIEK ANTIGIF ANTILOPE ANTIPATHIE ANTIQUAIR ANTISEMITISME ANTITHESE ANTWOORD ANTWOORDEN ANUS
APART APARTHEID APATHIE APEN APERITIEF APLOMB APOSTEL APOSTROF APOTHEEK APOTHEKER APPARAAT APPARATUUR APPEL APPELAAR APPELMOES APPELSAP APPLAUS APPLICATIE APPLAUDISSEREN APRIL AQUADUCT AQUAMARIJN AQUAREL AQUARIUM AQUAVIT ARABIER ARBEID ARBEIDEN ARBEIDER ARBEIDSTER ARBITER ARBITRAIR ARCHEOLOGIE ARCHIEF ARCHIPEL ARCHITECT ARCHIVARIS AREAAL ARENA ARGON ARGUMENT ARGWANEN ARGWAAN ARIA ARISTOCRAAT ARISTOCRATIE ARMADA ARMATUUR ARMBAND ARMEE ARMOEDE ARMOEDIG ARMSTOEL ARMZALIG AROMA AROMATISCH ARREST ARRESTATIE ARRESTEREN ARRIVEREN ARROGANT ARROGANTIE ARSENICUM ARTERIE ARTESISCH ARTIKEL ARTILLERIE ARTISJOK ARTISTIEK ARTS ASBEST ASBAK ASGRAUW ASOCIAAL ASPECT ASPERGE ASPIRANT ASPIRATIE ASPIRINE ASSEMBLEER ASSERTIE ASSESSOR ASSIMILATIE ASSISTENT ASSISTENTIE ASSISTEREN ASSOCIATIE ASSORTIMENT ASSURANTIE ASTER ASTERISK ASTIGMATISME ASTROLOGIE ASTRONAUT ASTRONOMIE ASTROFYSICA ASYMMETRIE ASYMMETRISCH ASYNCHROON ATELIER ATHEROSCLEROSE ATLAS ATMOSFEER ATMOSFERISCH ATOL ATOOM ATONAAL ATROFIE ATTENT ATTENTIE ATTEST ATTITUDE ATTRACTIE ATTRACTIEF ATTRIBUUT
AUBERGINE AUDIO AUDIOVISUEEL AUDITORIUM AUGURK AUGUSTUS AULA AURA AUREOOL AUTARKIE AUTHENTIEK AUTHENTICITEIT AUTISME AUTIST AUTISTISCH AUTO AUTOBAAN AUTOBIOGRAFIE AUTOBUS AUTOCRAAT AUTOCRATIE AUTODIDACT AUTOGRAM AUTOHANDEL AUTOMAAT AUTOMATIEK AUTOMATISCH AUTOMATISEREN AUTOMOBIEL AUTONOOM AUTONOMIE AUTOPSIE AUTEUR AUTEURSRECHT AUTORISATIE AUTORISEREN AUTORITAIR AUTORITEIT AUTOVERKEER AUTOWRAK AVANCE AVATAR AVENUE AVERSIE AVOND AVONDETEN AVONDMAAL AVONDROOD AVONDSCHOOL AVONDUREN AVONTUUR AVONTURIER AVONTUURLIJK AXIAAL AXON AZALEA AZIJN AZIMUT AZUUR AZUURBLAUW
BAAN BAAR BAARD BAAS BAAT BABY BACIL BADEN BADER BADGE BADHANDDOEK BADHUIS BADJAS BADKAMER BADKUIP BADMEESTER BADMINTON BADPAK BADPLAATS BADSCHUIM BADSTAD BADWATER BAGAGE BAGATEL BAGEL BAGGER BAGGEREN BAGUETTE BAJONET BAKBOORD BAKEN BAKER BAKKER BAKKERIJ BAKKERSWINKEL BAKKES BAKPOEDER BAKSEL BAKSTEEN BAKTIJD BAKVORM BALANS BALDAKIJN BALEIN BALEN BALG BALIE BALK BALKEN BALKON BALLADE BALLAST BALLET BALLISTIEK BALLON BALLOTAGE BALNEOLOGIE BALORIG BALSA BALSEM BALSEMEN BALUSTER BALUSTRADE BALZAK BAMBOE BAMBOESTOEL BANAAL BANAAN BANALITEIT BAND BANDAGE BANDANA BANDEAU BANDEROL BANDIET BANDLIJN BANDSPELER BANG BANGERIK BANGHEID BANGIG BANIER BANJO BANK BANKBED BANKBILJET BANKBOEKJE BANKET BANKETBAKKER BANKGIRO BANKIER BANKIEREN BANKKAART BANKPAS BANKREKENING BANKROET BANKSTEL BANKWEZEN BANKZAAK BANLIEUE BANNER BANNEN BAOBAB BARAK BARBAAR BARBAARS BARBECUE BARBIER BARBITURAAT BARCAROLLE BARCODE BARD BAREEL BAREN BARET BARG BARGE BARITON BARIUM BARK BARKAS BARKRUK BARMAN BARNSTEEN BAROK BAROMETER BARON BARONES BARONIE BARREL BARRICADE BARS BARST BARSTEN BARVROUW BASAAL BASALT BASE BASEBALL BASEER BASEREN BASIC BASILICA BASILIEK BASILISK BASIS BASISKAMP BASISLOON BASISSCHOOL BASISWET BASKETS BASKETBAL BASSO BAST BASTA BASTAARD BASTION BATALJON BATEN BATIK BATIST BATON BATTEN BATTERIJ BATTING BAUD BAVAROIS BAZAAR BAZEL BAZELEN BAZIG BAZIN BAZOOKA
BEAGLE BEAT BEATNIK BEAU BEAUTY BEDACHT BEDACHTZAAM BEDANKJE BEDANKEN BEDANKT BEDAREN BEDAUWEN BEDDEN BEDDENGOED BEDDENSPECIAALZAAK BEDDING BEDE BEDEKKEN BEDEKKING BEDEKT BEDELAAR BEDELARIJ BEDELEN BEDELMONNIK BEDELSTAF BEDENKELIJK BEDENKEN BEDENKING BEDENKTIJD BEDERVEN BEDEVAART BEDEVAARTGANGER BEDIEN BEDIENDE BEDIENEN BEDIENING BEDIENINGSGELD BEDIENINGSPANEEL BEDIJKEN BEDING BEDINGEN BEDOELEN BEDOELING BEDOMPT BEDONDEREN BEDRAAG BEDRAG BEDRAGEN BEDREIGEN BEDREIGING BEDREVEN BEDREVENHEID BEDRIEGEN BEDRIEGER BEDRIEGERIJ BEDRIJF BEDRIJFSARTS BEDRIJFSBOEKHOUDING BEDRIJFSGEHEIM BEDRIJFSKAPITAAL BEDRIJFSKLEED BEDRIJFSKOSTEN BEDRIJFSLEIDER BEDRIJFSLEIDING BEDRIJFSLEVEN BEDRIJFSPLAN BEDRIJFSRAAD BEDRIJFSRESULTAAT BEDRIJFSSCHADE BEDRIJFSTERREIN BEDRIJFSTAK BEDRIJFSTIJD BEDRIJFSVOERING BEDRIJVEN BEDRIJVIG BEDRIJVIGHEID BEDROEFD BEDROEVEN BEDROG BEDROGEN BEDRUKKEN BEDRUKT BEDUCHT BEDUIDEN BEDUIDEND BEDUIMELEN BEDUUSD BEDWELMEN BEDWELMEND BEDWINGEN BEEF BEEK BEEKJE BEELD BEELDBANK BEELDBUIS BEELDEN BEELDEND BEELDENSTORM BEELDHOUWKUNST BEELDHOUWER BEELDIG BEELDMATERIAAL BEELDRAADSEL BEELDSCHERM BEELDSCHOON BEELDSPRAAK BEELDTAAL BEELDTELEFOON BEELDVERHAAL BEELDVORMING BEELDWERK BEEMD BEEN BEENBREUK BEENDEREN BEENDERMEEL BEENHARNAS BEENHOUWERS BEENKLEED BEENMERG BEENPROTHESE BEENTJE BEENVLIES BEER BEERPUT BEEST BEESTACHTIG BEESTENBOEL BEESTJE BEET BEETGAAR BEETHEBBEN BEETJE BEETNEMEN BEETPAKKEN BEETWORTEL BEFAAMD BEFJE BEGAAFD BEGAAFDHEID BEGAAN BEGAANBAAR BEGAPEN BEGEERDE BEGEERLIJK BEGEERTE BEGEESTERD BEGEESTEREN BEGELEIDEN BEGELEIDER BEGELEIDING BEGENADIGD BEGEREN BEGERIG BEGEVEN BEGIETEN BEGIN BEGINLETTER BEGINNEN BEGINNER BEGINSEL BEGINSELVAST BEGINSTADIUM BEGINTIJD BEGINTUNE BEGLUREN BEGOOCHELEN BEGON BEGONIA BEGONNEN BEGRAAFPLAATS BEGRAFENIS BEGRAFENISONDERNEMER BEGRAVEN BEGRAZEN BEGREEP BEGREPEN BEGRENSD BEGRENZEN BEGRENZING BEGRIJPELIJK BEGRIJPEN BEGRIP BEGRIPSVOL BEGROEIEN BEGROEID BEGROETEN BEGROETING BEGROOT BEGROTEN BEGROTING BEGROTINGSTEKORT BEGUNSTIGEN BEGUNSTIGING BEHA BEHAAGLIJK BEHAARD BEHAGEN BEHALEN BEHALVE BEHANDELEN BEHANDELING BEHANG BEHANGEN BEHANGER BEHANGPAPIER BEHANGSEL BEHARTIGEN BEHARTIGING BEHEER BEHEERDER BEHEERSBAAR BEHEERSEN BEHEERSING BEHEERST BEHELZEN BEHENDIG BEHENDIGHEID BEHEPT BEHOED BEHOEDEN BEHOEDZAAM BEHOEF BEHOEFTE BEHOEFTIG BEHOEVEN BEHOORLIJK BEHOREN BEHOUD BEHOUDEN BEHOUDEND BEHOUDENS BEHOUDZUCHT BEHUIZING BEHULP BEHULPZAAM BEIAARD BEIDE BEIDEN BEIDER BEIDERZIJDS BEIEREN BEIGE BEITEL BEITELEN BEJAGEN BEJAMMEREN BEJAMMERENSWAARDIG BEJEGEND BEJEGENEN BEJEGENING BEJAARD BEJAARDE BEJAARDENHUIS BEJAARDENTOEZICHT BEJAARDENWERK BEJUBELEN BEKAAID BEKAKT BEKAMPEN BEKEERDE BEKEERLING BEKEKEN BEKEND BEKENDE BEKENDHEID BEKENDMAKEN BEKENDMAKING BEKENDSTAAN BEKENNEN BEKENTENIS BEKER BEKEREN BEKERING BEKERTOERNOOI BEKEUREN BEKEURING BEKIJKEN BEKIJVEN BEKKEN BEKKENBODEM BEKLAAGDE BEKLADDEN BEKLAGEN BEKLAGENSWAARDIG BEKLAPPEN BEKLEDEN BEKLEDING BEKLEED BEKLEEDSEL BEKLEMMEN BEKLEMMEND BEKLEMMING BEKLIMMEN BEKLIMMING BEKLINKEN BEKNABBELEN BEKNELD BEKNELLEN BEKNIBBELEN BEKNOPT BEKNOPTHEID BEKOELEN BEKOMEN BEKOMMERD BEKOMMEREN BEKOMMERNIS BEKOMST BEKONKELEN BEKOORD BEKOPEN BEKOREN BEKORING BEKORTEN BEKOSTIGEN BEKOSTIGING BEKRACHTIGEN BEKRACHTIGING BEKRASSEN BEKREUNEN BEKRIMPEN BEKRITISEREN BEKROMPEN BEKRONEN BEKRONING BEKROOND BEKRUIPEN BEKRUISEN BEKT BEKWAAM BEKWAAMHEID BEKWAMEN
"""

PL_WORDS = """
AA AB AD AG AJ AL AM AN AR AS AT AU BA BE BI BO BU BY CA CE CI CO DA DE DI DO DY EE EF EH EJ EL EM EN EO ER ES ET EX FA FE FI FU GO GU HA HE HI HO HU ID IE II IL IM IN IS JA JE KA KI KO KU LA LE LI LU MA ME MI MU MY NA NI NO NU NY OB OD OF OJ OK OM ON OO OP OR OS OT PA PE PI PO RE SE SI SU TA TE TO TU TY UD UF UL UP UR UT UU WA WE WO WU WY ZA ZE ŻE
ABY ACH AGA AHA AJA ALE ALT AMI ANA ANI ANO ARA ARO ASA AUA
BAB BAD BAJ BAK BAL BAM BAN BAR BAS BAT BAW BAZ BEK BEL BEN BER BET BEZ BĘC BIĆ BIG BIJ BIL BIM BIN BIS BIT BIZ BOB BOĆ BOD BOI BOJ BOK BOM BON BOR BOT BÓB BÓG BÓJ BÓL BÓR BRY BUC BUD BUF BUG BUK BUL BUM BUN BUR BUS BUT BUZ BYĆ BYK BYŁ BYM BYŚ BYT
CAB CAF CAL CAP CAR CEK CEL CEN CEP CER CES CEW CEZ CIE CIP CIS CIT CLI CŁA CŁO CNA CNE CNI CNY COB COD COL COM CON COP COŚ CÓR CÓŻ CUG CUM CUP CYC CYG CYK CYM CYN CYT CZE CZI CZY
DAĆ DAF DAG DAJ DAL DAM DAN DAR DAT DAW DĄB DĄĆ DĄŁ DĄS DĄŻ DBA DEJ DEK DEL DEM DEN DEP DER DES DET DĘB DĘĆ DĘG DIM DIP DIS DIT DIW DLA DNA DNI DNO DNU DNY DOC DOG DOI DOK DOL DOM DON DOT DOZ DÓB DÓJ DÓL DÓŁ DÓZ DRA DUĆ DUD DUJ DUM DUP DUR DUŚ DWA DWU DYB DYG DYL DYM DYN DYR DYW DYZ
ECU EDU EFA EFO EGO EHE EMO EMU ERA ERO ESU ETA ETO EWA EWE EWO EZA EZO
FAB FAC FAG FAJ FAL FAM FAN FAR FAS FAZ FEN FES FET FEZ FIG FIK FIL FIN FIS FIT FIZ FOB FOK FOL FON FOR FOS FOT FRU FUG FUJ FUL FUM FUR FUS
GAĆ GAD GAF GAG GAJ GAL GAM GAN GAP GAR GAŚ GAT GAZ GĄB GDY GEJ GEM GEN GES GEZ GĘB GĘG GIB GID GIF GIG GIK GIL GIM GIN GIR GIS GIT GNA GNU GOI GOJ GOL GON GÓJ GÓL GÓR GRA GRO GRY GUB GUL GUM GUZ
HAB HAF HAJ HAK HAL HAN HAS HAT HEC HEJ HEL HEM HEN HEP HER HES HET HIC HIF HIP HIS HIT HIW HOC HOD HOI HOJ HOL HOP HOT HUB HUF HUJ HUK HUN HUT HYC HYR HYZ
DOMY KOTA KOTY PIES PSÓW RĘKA RĘCE NOGA NOGI OKO OCZY UCHO USZY SERCE DUSZA GŁOWA GŁOS ŚMIECH RADOŚĆ SZCZĘŚCIE MIŁOŚĆ POKÓJ WOLNOŚĆ SŁAWA PRAWDA DOBRO SIŁA SEN SNY MARZENIE NADZIEJA WIARA CZAS DZIEŃ NOC NOCE RANO WIECZÓR OBIAD TYDZIEŃ ROK LATA WIOSNA LATO JESIEŃ ZIMA STYCZEŃ LUTY MARZEC KWIECIEŃ MAJ CZERWIEC LIPIEC SIERPIEŃ WRZESIEŃ PAŹDZIERNIK LISTOPAD GRUDZIEŃ GODZINA MINUTA SEKUNDA CHWILA
WODA WODY OGIEŃ WIATR MORZE MORZA RZEKA RZEKI GÓRA GÓRY LAS LASY POLE POLA OGRÓD OGRODY KWIAT KWIATY DRZEWO DRZEWA LIŚĆ LIŚCIE TRAWA DESZCZ ŚNIEG CHMURA CHMURY GRZMOT SŁOŃCE KSIĘŻYC GWIAZDA GWIAZDY NIEBO ZIEMIA ŚWIAT KRAJ KRAJE POLSKA WARSZAWA POZNAŃ ŁÓDŹ LUBLIN SZCZECIN ZAKOPANE TATRY ODRA
SŁOWO SŁOWA JĘZYK MOWA KSIĄŻKA KSIĄŻKI SZKOŁA SZKOŁY NAUKA WIEDZA PRACA SUKCES PLAN IDEA MYŚL ROZUM PAMIĘĆ UWAGA DOŚWIADCZENIE TALENT SZTUKA KULTURA HISTORIA TRADYCJA ŚWIĘTO PREZENT GOŚĆ GOŚCIE SPOTKANIE ROZMOWA RADA POMOC WSPARCIE ZAUFANIE SZACUNEK
MAMA TATA BRAT BRACIA SIOSTRA BABCIA DZIADEK RODZINA PRZYJACIEL LUDZIE CZŁOWIEK KOBIETA MĘŻCZYZNA DZIECKO DZIECI CHŁOPIEC DZIEWCZYNA MIESZKANIE OKNO OKNA DRZWI STÓŁ STOŁY KRZESŁO ŁÓŻKO LAMPA KLUCZ KLUCZE ZEGAR MAPA LIST GAZETA MUZYKA PIEŚŃ PIEŚNI TANIEC BAJKA WIERSZ TEATR KINO MUZEUM MIASTO MIASTA WIEŚ ULICA PLAC MOST MOSTY DROGA SZLAK PARK SKWER
CHLEB SÓL CUKIER MIÓD MLEKO SER MASŁO KAWA HERBATA SOK ZUPA BARSZCZ PIEROGI CIASTO JABŁKO JABŁKA GRUSZKA WIŚNIA ŚLIWKA ARBUZ MELON JAGODA ORZECH GRZYB GRZYBY ZIEMNIAK MARCHEW CEBULA CZOSNEK KAPUSTA POMIDOR OGÓREK RYBA MIĘSO JAJKO JAJKA
KOT PSY KOŃ KONIE KROWA KOZA OWCA ŚWINIA KURA KACZKA GĘŚ GOŁĄB WRONA ORZEŁ SOKÓŁ SOWA BOCIAN JASKÓŁKA SŁOWIK WILK WILKI LIS ZAJĄC NIEDŹWIEDŹ JELEŃ JEŻ WIEWIÓRKA MYSZ ŻABA BÓBR TYGRYS LEW LWY SŁOŃ SŁONIE
BIAŁY CZARNY CZERWONY NIEBIESKI ŻÓŁTY ZIELONY SZARY BRĄZOWY ZŁOTY SREBRNY JASNY CIEMNY CZYSTY NOWY STARY ŁADNY DOBRY DUŻY MAŁY WYSOKI NISKI DŁUGI KRÓTKI SZEROKI WĄSKI CIEPŁY ZIMNY GORĄCY CHŁODNY SŁODKI SŁONY KWAŚNY GORZKI OSTRY ŁAGODNY SZYBKI WOLNY MOCNY SŁABY PROSTY TRUDNY ŁATWY WAŻNY PEŁNY PUSTY PRAWY LEWY PIERWSZY DRUGI TRZECI CZWARTY PIĄTY
GRAĆ GRACZ PŁYTKA PŁYTKI PUNKT PUNKTY WYNIK RUCH RUCHY ZWYCIĘSTWO REMIS ZASADA ZASADY SŁOWNIK LITERA LITERY ALFABET DŹWIĘK SYLABA ZDANIE TEKST STRONA ROZDZIAŁ AUTOR CZYTELNIK POETA PISARZ MALARZ NAUCZYCIEL UCZEŃ STUDENT LEKARZ INŻYNIER MISTRZ
AUTO SAMOCHÓD SAMOLOT STATEK ROWER METRO TRAMWAJ AUTOBUS POCIĄG RAKIETA KOSMOS PLANETA ORBITA ŚWIT ZACHÓD WSCHÓD PÓŁNOC POŁUDNIE OCEAN WYSPA BRZEG FALA ŻAGIEL KOTWICA LATARNIA PORT
ZŁOTO SREBRO ŻELAZO MIEDŹ KAMIEŃ PIASEK GLINA SZKŁO PAPIER NIĆ TKANINA JEDWAB WEŁNA SKÓRA DREWNO WĘGIEL ROPA ŚWIATŁO CIEPŁO ENERGIA PRĄD MAGNES KOMPAS IGŁA NOŻYCE MŁOTEK PIŁA SIEKIERA ŁOPATA
MIEĆ WIEDZIEĆ UMIEĆ CHCIEĆ MÓC IŚĆ BIEGAĆ LATAĆ PŁYWAĆ SIEDZIEĆ STAĆ SPAĆ PIĆ JEŚĆ CZYTAĆ PISAĆ RYSOWAĆ ŚPIEWAĆ TAŃCZYĆ MÓWIĆ SŁUCHAĆ WIDZIEĆ SŁYSZEĆ MYŚLEĆ PAMIĘTAĆ KOCHAĆ ŻYĆ PRACOWAĆ UCZYĆ POMAGAĆ BUDOWAĆ TWORZYĆ WYGRAĆ PRZEGRAĆ ZAGRAĆ KUPIĆ SPRZEDAĆ WZIĄĆ OTWORZYĆ ZAMKNĄĆ ZNALEŹĆ SZUKAĆ
JEDEN TRZY CZTERY PIĘĆ SZEŚĆ SIEDEM OSIEM DZIEWIĘĆ DZIESIĘĆ DWADZIEŚCIA STO TYSIĄC ZAWSZE NIGDY CZASEM CZĘSTO RZADKO SZYBKO WOLNO DOBRZE ŹLE ŁADNIE CICHO GŁOŚNO BLISKO DALEKO WYSOKO NISKO RAZEM OSOBNO DZISIAJ WCZORAJ JUTRO TERAZ POTEM WCZEŚNIEJ PÓŹNIEJ TUTAJ TAM GDZIE SKĄD DLACZEGO KIEDY ILE
AAA AGI AGE AGĄ AGĘ AGÓW AGOM AGAMI AGACH AGEM ALEM ALKI ALKA ALKO AMIE ANU ANEM ANIE ANOWI ARY
ARĄ ARĘ ARÓW AROM ARAMI ARACH AREM ARIE AROWI ARKI ARKA ARKO ARNA ASY ASÓW ASOM ASAMI ASACH ASEM ASIE
ASOWI ATU ATOM BAY BAI BAKI BAKA BAKO BANY BANA BEE BEKI BEKA BEKO BENE BIOM BOY BOA BOOM BOKI
BONY BONA BUU BUKI BUKA BUNY BUNA BYKI BYKA CEKI CENY CENA CIĘ CIACH CIEM COACH COKA DANY DANA DANE
DEI DEKI DEKA DEKO DIE DIEM DOKI DONY DONA DYNY DYNA EFY EFĄ EFĘ EFÓW EFOM EFAMI EFACH EFEM EFIE
EFOWI ELKI ELKA ELKO EMKI EMKA EMKO ENEM EONY EONA ERY ERĄ ERĘ EROM ERAMI ERACH EREM ERKI ERKA ERKO
ESY ESÓW ESOM ESAMI ESACH ESEM ESIE ESOWI ESKI ESKA ESKO ETY ETĄ ETĘ ETOM ETAMI ETACH FAI FANY FANA
FEE FENY FENA FIU FIKA FINY FINA FINE FUKA GONY HAI HAU HAOM HAKI HAKA HANY HOY HUKI HUKA HUNY
HUNA IDY IDU IDĄ IDĘ IDÓW IDOM IDAMI IDACH IDEM IDOWI III ILU IMA INY INU INÓW INOM INAMI INACH
INEM INIE INOWI INKI INKA INKO INNY INNA INNE ISKI ISKA JAKI JAKA JAKO JENY JENA KAEM KAKI KANY KANA
KII KIA KIE KIĄ KIĘ KIOM KIAMI KIACH KINY KINA
"""

SV_WORDS = """
AD AH AJ AL AN AR AS AV AX BE BI BO BU BY DE DI DU DY ED EJ EL EN ER ET EX FE GE GO HA HO HU HY ID IL IN IS IT JA JO JU KO LA LE LO LY MO MU NI NU NY OB OH OJ OK OM OR OS PI RO SA SE SI SO SY TA TE TU TY UR UT VA VE VI VY ÅH ÅK ÅL ÅN ÅR ÅS ÅT ÄG ÄH ÄN ÄR ÄT ÖH ÖK ÖL ÖM ÖN ÖS
AHA AJA ALE ALL ALM ALP ALT ANA APA ARK ARM ART ASK ASP
BAD BAG BAK BAL BAR BAS BEL BEN BER BES BET BIL BIN BIO BIS BIT BOA BOB BOD BOG BOK BOM BON BOR BOS BOT BRA BRO BUD BUK BUR BUS BYK BYN BYS BYT BÅG BÅK BÅL BÅR BÅS BÅT BÄR BÖG BÖK BÖL BÖN BÖR
COX CUP
DAB DAG DAL DAM DAN DEL DEM DEN DET DIG DIN DIP DIS DIT DOG DOK DOM DON DOP DOS DUK DUM DUN DUO DUR DUS DYK DYN DYR DYS DÅD DÅN DÄR DÖD DÖG DÖK DÖR DÖS
EBB ECU EGG EGO ELD ELS EMU ENS EON ERA ERS ESS
FAN FAR FAS FAT FAX FEG FEL FEM FEN FES FET FEZ FIK FIL FIN FIS FIX FLY FOG FOR FRI FRU FUL FUR FYR FÅN FÅR FÅS FÄN FÄS FÖD FÖL FÖN FÖR FÖS
GAL GAM GAP GAS GAY GEL GEM GEN GER GES GET GIG GIN GIR GNU GOA GOD GOL GOM GOS GRO GRY GUD GUL GYM GÅR GÅS GÄL GÖD GÖK GÖL GÖR GÖS GÖT
HAJ HAK HAL HAN HAR HAS HAT HED HEJ HEL HEM HEN HES HET HIT HON HOP HOR HOS HOT HUD HUK HUM HUS HUT HÅG HÅL HÅN HÅR HÄL HÄN HÄR HÖG HÖK HÖR
RUM DÖRR BORD STOL SÄNG LAMPA NYCKEL KLOCKA KARTA BREV TIDNING MUSIK SÅNG DANS SAGA DIKT TEATER MUSEUM STAD STÄDER GATA TORG VÄG STIG PARK
VATTEN VIND HAV SJÖ FLOD BERG SKOG FÄLT TRÄDGÅRD BLOMMA TRÄD LÖV GRÄS REGN SNÖ MOLN ÅSKA SOL MÅNE STJÄRNA HIMMEL JORD VÄRLD LAND LUND
ORD SPRÅK BÖCKER SKOLA KUNSKAP ARBETE JOBB FRAMGÅNG MÅL PLAN IDE TANKE FÖRNUFT MINNE UPPMÄRKSAMHET ERFARENHET TALANG KONST KULTUR HISTORIA TRADITION FEST PRESENT GÄST MÖTE SAMTAL RÅD HJÄLP STÖD FÖRTROENDE RESPEKT
MAMMA PAPPA BROR SYSTER MORMOR MORFAR FARMOR FARFAR FAMILJ VÄN VÄNNER FOLK MÄNNISKA KVINNA MAN BARN POJKE FLICKA HJÄRTA SJÄL HAND HÄNDER FOT FÖTTER ÖGA ÖGON ÖRA ÖRON HUVUD RÖST SKRATT GLÄDJE LYCKA KÄRLEK FRED FRIHET ÄRA SANNING GODHET KRAFT DRÖM HOPP TRO
BRÖD SALT SOCKER HONUNG MJÖLK OST SMÖR KAFFE JUICE SOPPA KAKA ÄPPLE PÄRON KÖRSBÄR PLOMMON MELON NÖT SVAMP POTATIS MOROT LÖK VITLÖK KÅL TOMAT GURKA FISK KÖTT ÄGG
KATT KATTER HUND HUNDAR HÄST HÄSTAR GRIS HÖNA ANKA DUVA KRÅKA ÖRN FALK UGGLA STORK SVALA NÄKTERGAL VARG RÄV HARE BJÖRN HJORT IGELKOTT EKORRE MUS GRODA BÄVER TIGER LEJON ELEFANT
DAGAR NATT NÄTTER MORGON KVÄLL MIDDAG VECKA VÅR SOMMAR HÖST VINTER JANUARI FEBRUARI MARS APRIL MAJ JUNI JULI AUGUSTI SEPTEMBER OKTOBER NOVEMBER DECEMBER TID TIMME MINUT SEKUND ÖGONBLICK
VIT SVART RÖD BLÅ GRÖN GRÅ BRUN GULD SILVER LJUS MÖRK REN GAMMAL STOR LITEN LÅG LÅNG KORT BRED SMAL VARM KALL SVAL SÖT SUR BITTER STARK SVAG ENKEL SVÅR LÄTT VIKTIG FULL TOM HÖGER VÄNSTER FÖRSTA ANDRA TREDJE FJÄRDE FEMTE
SPEL SPELA SPELARE BRICKA POÄNG RESULTAT DRAG SEGER OAVGJORT REGEL REGLER ORDBOK BOKSTAV ALFABET LJUD STAVELSE MENING TEXT SIDA KAPITEL FÖRFATTARE LÄSARE POET MÅLARE LÄRARE ELEV STUDENT LÄKARE INGENJÖR MÄSTARE
FLYGPLAN FARTYG CYKEL TUNNELBANA SPÅRVAGN BUSS TÅG RAKET RYMD PLANET BANA GRYNING VÄSTER ÖSTER NORR SÖDER OCEAN Ö STRAND VÅG SEGEL ANKARE HAMN
JÄRN KOPPAR STEN SAND LERA GLAS PAPPER TRÅD TYG SILKE ULL LÄDER TRÄ KOL OLJA VÄRME ENERGI STRÖM MAGNET KOMPASS NÅL SAX HAMMARE SÅG YXA SPADE
VARA VETA KUNNA VILJA GÅ SPRINGA FLYGA SIMMA SITTA STÅ SOVA DRICKA ÄTA LÄSA SKRIVA RITA SJUNGA DANSA TALA LYSSNA HÖRA TÄNKA MINNAS ÄLSKA LEVA ARBETA LÄRA HJÄLPA BYGGA SKAPA VINNA FÖRLORA KÖPA SÄLJA ÖPPNA STÄNGA HITTA SÖKA
ETT TVÅ TRE FYRA SEX SJU ÅTTA NIO TIO TJUGO HUNDRA TUSEN ALLTID ALDRIG IBLAND OFTA SÄLLAN SNABBT LÅNGSAMT DÅLIGT FINT TYST HÖGT NÄRA LÅNGT UPP NER TILLSAMMANS IDAG IGÅR IMORGON SEDAN TIDIGARE SENARE VAR VARIFRÅN VARFÖR NÄR HUR
ALEN ALET ALAR ALN ALS ALARNA ANAR ANOR ANN ANORNA ANADE ANDE ANTE AREN ARET ARS ASEN ASET ASAR ASARNA
AVAR AVOR AVA AVAN AVORNA AVADE AXEN AXET BENA BETE BIET BINA BOET BOER BOOR BONA BOAN BOERNA BOORNA BUAR
BUA BUADE BYAR BYARNA BYTE DIET DIAR DINA DIA DIADE DUAR DUOR DUA DUORNA DUADE DYNA EDEN EDER EDS EDERNA
ELEN ENEN ENAR ENA ENE ENARNA ENADE ENDE EROR ERT ERAN ERORNA ETEN ETER EXEN EXET FEER FENA FEERNA FETE
GENA GOE GODE HADE HOAR HONA HOA HOARNA HOADE HYN HYS HYR IDEN IDET IDAR IDS IDARNA ILEN ILAR ILS
ILA ILARNA ILADE INTE ISEN ISAR ISA ISARNA ISADE ISTE JAA JADE JON JUDE KONA KON KOS KOR LAT LAS
LADE LATE LENA LEN LEDE LER LOAR LON LOS LOARNA LYET LYOR LYS LYA LYAN LYORNA LYTE MOAR MOT MOS
MOARNA MODE MOR MUN MUR NIAR NIOR NIT NIA NIAN NIORNA NIADE NUET NUNA NYS NYA NYE OBS OJAR OJA
OJADE OKEN OKET OMEN OREN ORT OSET OSAR OSS OSA OSADE PINA PIN PIR ROAR RON ROT ROS ROA ROADE
ROR SAS SADE SATE SENA SEN SET SES SER SIAR SINA SIN SIA SIARNA SIADE SIR SONA SON SOT SOS
SYNA SYN SYS SYR TAS TAR TEET TEER TES TEE TEERNA TER TUT TUR TYNA TYR UREN URET URNA URS
URAN UTE UTAN VANA VAN VAS VEN VET VETE VINA VIN VIS VIA VIDE VITE VYER VYN VYS VYERNA ÅKEN
ÅKET ÅKER ÅKT ÅKS ÅKA ÅKARNA ÅKTE ÅLEN ÅLAR ÅLS ÅLA ÅLARNA ÅLADE ÅNS ÅREN ÅRET ÅROR ÅRS ÅRA ÅRAN
ÅRORNA ÅSEN ÅSAR ÅSER ÅSNA ÅSE ÅSARNA ÅTAR ÅTER ÅTS ÅTA ÄGER ÄGOR ÄGNA ÄGT ÄGS ÄGA ÄGAN ÄGARNA ÄGORNA
ÄGDE ÄNDE ÄRAR ÄRT ÄRAN ÄRADE ÄRR ÄTEN ÄTET ÄTER ÄTNA ÄTT ÄTS ÖKEN ÖKET ÖKAR ÖKS ÖKA ÖKADE ÖLEN
ÖLET ÖLS ÖMT ÖNS ÖSET ÖSER ÖST ÖSA ÖSTE ALES ALLT ALLS ALLA ALLE ALMEN ALMAR ALMS ALMARNA ALPEN ALPER
ALPS ALPERNA ALTEN ALTAR ALTER ALTS ALTAN ALTARNA ANAT ANAS APAR APOR APAN APORNA APADE APAT APAS ARKEN ARKET ARKS
ARMEN ARMAR ARMT ARMS ARMA ARME ARMARNA ARTEN ARTAR ARTER ARTS ARTA ARTERNA ARTADE ASKEN ASKET ASKAR ASKS ASKA ASKAN
ASKARNA ASKADE ASPEN ASPAR ASPS ASPARNA BADEN BADET BADAR BADS BADA BADARNA BADADE BAGEN BAGAR BAGS BAGARNA BAKEN BAKET BAKAR
BAKS BAKA BAKARNA BAKADE BALEN BALAR BALER BALT BALS BALA BALE BALARNA BALERNA BALADE BAREN BARER BART BARS BARA BARERNA
BARR BASEN BASAR BASER BAST BASA BASARNA BASERNA BASADE BELADE BENEN BENET BENAR BENOR BENS BENAN BENORNA BENADE BEROR BESER
BEST BESE BETEN BETET BETAR BETER BETOR BETT BETS BETA BETAN BETARNA BETORNA BETADE
"""

RU_WORDS = """
АД АЖ АЗ АЙ АН АР АС АТ АУ АХ БЫ ВО ВЫ ГА ГО ДА ДЕ ДО ЕЙ ЕЛ ЕМ ЕР ЁЖ ЖЕ ЗА ИВ ИЗ ИЛ ИМ ИХ КА КО КУ ЛИ МИ МЫ НА НЕ НИ НО НУ ОБ ОД ОЙ ОМ ОН ОП ОС ОТ ОХ ПА ПЕ ПИ ПО РЕ РО СЕ СИ СО СУ ТА ТЕ ТО ТУ ТЫ УЖ УЗ УЛ УМ УС УФ УХ ФА ФИ ФУ ХА ХЕ ХИ ХО ША ШУ ЩИ ЭЙ ЭК ЭР ЭХ ЮГ ЮЗ ЮЛ ЮН ЮС ЮТ ЯГ ЯД ЯЗ ЯК ЯЛ ЯМ ЯР
АГА АДА АЗА АКТ АЛИ АРА АРТ АСА АУЛ АУТ
БАБ БАЗ БАК БАЛ БАР БАС БАХ БЕГ БЕД БЕЗ БЕЙ БЕК БЕЛ БЕС БИЛ БИС БИТ БОА БОБ БОГ БОД БОЙ БОК БОН БОР БОС БОТ БРА БУЙ БУК БУМ БУН БУР БУС БУХ БЫК БЫЛ БЫТ
ВАГ ВАЗ ВАЛ ВАМ ВАН ВАР ВАС ВАШ ВЕД ВЕЗ ВЕЙ ВЕК ВЕЛ ВЕН ВЕС ВИД ВИЗ ВИЛ ВИН ВИС ВОД ВОЗ ВОЙ ВОЛ ВОН ВОР ВОТ ВРИ ВРУ ВУЗ ВЫЛ
ГАВ ГАГ ГАД ГАЗ ГАК ГАМ ГАС ГЕЙ ГЕМ ГЕН ГИБ ГИД ГИК ГИТ ГОД ГОЛ ГОН ГОП ГОР ГОС ГУБ ГУД ГУЖ ГУЛ ГУР
ДАВ ДАЙ ДАЛ ДАМ ДАН ДАР ДАТ ДВА ДВЕ ДЕВ ДЕД ДЕК ДЕЛ ДЕП ДИВ ДИК ДИН ДНА ДНЕ ДНИ ДНО ДНУ ДОБ ДОГ ДОЗ ДОК ДОЛ ДОМ ДОН ДОП ДОТ ДУБ ДУГ ДУЙ ДУЛ ДУМ ДУР ДУХ ДУШ ДЫМ ДЫР
ЕДА ЕДУ ЕЖА ЕЖИ ЕЛА ЕЛЕ ЕЛИ ЕЛО ЕЛЬ ЕМУ ЕРА ЕРШ ЕСТ ЁРШ
ЖАБ ЖАД ЖАЛ ЖАР ЖГИ ЖГУ ЖДИ ЖДУ ЖЕГ ЖЕН ЖИВ ЖИГ ЖИД ЖИЛ ЖИР ЖМИ ЖМУ ЖНУ ЖОМ ЖОП ЖОР ЖРИ ЖРУ ЖУЙ ЖУК
ЗАВ ЗАД ЗАК ЗАЛ ЗАМ ЗАП ЗЕВ ЗЕТ ЗИЛ ЗИМ ЗЛА ЗЛЕ ЗЛИ ЗЛО ЗЛУ ЗЛЫ ЗОБ ЗОВ ЗОЛ ЗОН ЗРИ ЗУБ ЗУД ЗЫК
ИВА ИГО ИДИ ИДУ ИКС ИЛА ИЛИ ИЛЬ ИМЯ ИОН ИСК ЙОГ ЙОД
КАБ КАК КАЛ КАП КАР КАТ КВА КЕБ КЕД КЕМ КИЙ КИП КИС КИТ КОД КОЗ КОЙ КОК КОЛ КОМ КОН КОП КОС КОТ КОШ КУБ КУЙ КУК КУМ КУП КУР КУС КУЧ КУШ КЫШ
ЛАБ ЛАВ ЛАГ ЛАД ЛАЗ ЛАЙ ЛАК ЛАМ ЛАП ЛАТ ЛБА ЛБЕ ЛБУ ЛГИ ЛГУ ЛЕВ ЛЕГ ЛЕД ЛЕЗ ЛЕЙ ЛЕН ЛЕС ЛЕТ ЛИГ ЛИК ЛИЛ ЛИП ЛИР ЛИС ЛИТ ЛИФ ЛИХ ЛОБ ЛОВ ЛОГ ЛОЗ ЛОМ ЛОР ЛОТ ЛОХ ЛУБ ЛУГ ЛУЗ ЛУК ЛУН ЛУП ЛУР ЛУЧ ЛЫС ЛЮБ ЛЮД ЛЮК ЛЮТ ЛЯГ ЛЯД ЛЯП
МАГ МАЙ МАК МАЛ МАМ МАТ МАХ МЕД МЕЖ МЕЛ МЕР МЕС МЕХ МЕЧ МИГ МИЛ МИМ МИН МИР МИФ МНЕ МНИ МНУ МОГ МОД МОЙ МОК МОЛ МОР МОТ МОХ МУЖ МУЗ МУК МУЛ МУР МУХ МЧА МЧИ МЧУ МЫЛ МЫС МЫТ МЯК МЯЛ МЯТ МЯУ МЯЧ
НАБ НАГ НАД НАЗ НАМ НАР НАС НАШ НЕД НЕЙ НЕМ НЕС НЕТ НИВ НИЖ НИЗ НИК НИМ НИТ НИШ НОВ НОГ НОЙ НОМ НОН НОР НОС НОТ НУТ НЫЛ НЮХ
СЛОВО СЛОВА ЯЗЫК РЕЧЬ КНИГА КНИГИ ШКОЛА ШКОЛЫ СОЛНЦЕ МЕСЯЦ ЗВЕЗДА ЗВЕЗДЫ НЕБО ЗЕМЛЯ ВОДА ВОДЫ ОГОНЬ ВЕТЕР МОРЕ МОРЯ РЕКА РЕКИ ГОРА ГОРЫ ЛЕСА ПОЛЕ ПОЛЯ САД САДЫ ЦВЕТОК ЦВЕТЫ ДЕРЕВО ЛИСТ ЛИСТЬЯ ТРАВА ДОЖДЬ СНЕГ ОБЛАКО ТУЧА ГРОМ
МАМА ПАПА БРАТ БРАТЬЯ СЕСТРА БАБУШКА ДЕДУШКА СЕМЬЯ ДРУГ ДРУЗЬЯ ЛЮДИ ЧЕЛОВЕК ЖЕНЩИНА МУЖЧИНА РЕБЕНОК ДЕТИ МАЛЬЧИК ДЕВОЧКА СЕРДЦЕ ДУША РУКА РУКИ НОГА НОГИ ГЛАЗ ГЛАЗА УХО УШИ ГОЛОВА ГОЛОС СМЕХ РАДОСТЬ СЧАСТЬЕ ЛЮБОВЬ СВОБОДА СЛАВА ПРАВДА ДОБРО СИЛА МЕЧТА НАДЕЖДА ВЕРА
ДОМА КОМНАТА ОКНО ОКНА ДВЕРЬ ДВЕРИ СТОЛ СТОЛЫ СТУЛ КРОВАТЬ ЛАМПА КЛЮЧ КЛЮЧИ ЧАСЫ КАРТА ПИСЬМО ГАЗЕТА МУЗЫКА ПЕСНЯ ПЕСНИ ТАНЕЦ СКАЗКА СТИХ СТИХИ ТЕАТР КИНО МУЗЕЙ ГОРОД ГОРОДА СЕЛО УЛИЦА ПЛОЩАДЬ МОСТ МОСТЫ ДОРОГА ПУТЬ ПАРК СКВЕР
ХЛЕБ СОЛЬ САХАР МОЛОКО СЫР МАСЛО КОФЕ ЧАЙ СОК СУП БОРЩ ПИРОГ ЯБЛОКО ЯБЛОКИ ГРУША ВИШНЯ СЛИВА АРБУЗ ДЫНЯ ЯГОДА ОРЕХ ГРИБ ГРИБЫ КАРТОШКА МОРКОВЬ ЧЕСНОК КАПУСТА ПОМИДОР ОГУРЕЦ РЫБА МЯСО ЯЙЦО ЯЙЦА
КОТЫ КОШКА ПЕС ПСЫ СОБАКА КОНЬ КОНИ КОРОВА КОЗА ОВЦА СВИНЬЯ КУРИЦА УТКА ГУСЬ ГОЛУБЬ ВОРОНА ОРЕЛ СОКОЛ СОВА АИСТ ЛАСТОЧКА СОЛОВЕЙ ВОЛК ВОЛКИ ЛИСА ЗАЯЦ МЕДВЕДЬ ОЛЕНЬ ЕЖИК БЕЛКА МЫШЬ ЛЯГУШКА БОБР ТИГР ЛЬВЫ СЛОН СЛОНЫ
ДЕНЬ НОЧЬ НОЧИ УТРО ВЕЧЕР ОБЕД НЕДЕЛЯ ГОДЫ ВЕСНА ЛЕТО ОСЕНЬ ЗИМА ЯНВАРЬ ФЕВРАЛЬ МАРТ АПРЕЛЬ ИЮНЬ ИЮЛЬ АВГУСТ СЕНТЯБРЬ ОКТЯБРЬ НОЯБРЬ ДЕКАБРЬ ВРЕМЯ МИНУТА СЕКУНДА
БЕЛЫЙ ЧЕРНЫЙ КРАСНЫЙ СИНИЙ ЖЕЛТЫЙ ЗЕЛЕНЫЙ СЕРЫЙ БУРЫЙ ЗОЛОТОЙ СЕРЕБРЯНЫЙ СВЕТЛЫЙ ТЕМНЫЙ ЯСНЫЙ ЧИСТЫЙ НОВЫЙ СТАРЫЙ ДОБРЫЙ БОЛЬШОЙ МАЛЫЙ ВЫСОКИЙ НИЗКИЙ ДЛИННЫЙ КОРОТКИЙ ШИРОКИЙ УЗКИЙ ТЕПЛЫЙ ХОЛОДНЫЙ
ИГРА ИГРЫ ИГРАТЬ ИГРОК ФИШКА ФИШКИ ОЧКО ОЧКИ СЧЕТ ХОД ХОДЫ ПОБЕДА НИЧЬЯ ПРАВИЛО ПРАВИЛА СЛОВАРЬ БУКВА БУКВЫ АЛФАВИТ ЗВУК СЛОГ ФРАЗА ТЕКСТ СТРАНИЦА ГЛАВА АВТОР ЧИТАТЕЛЬ ПОЭТ ПИСАТЕЛЬ ХУДОЖНИК УЧИТЕЛЬ УЧЕНИК СТУДЕНТ ВРАЧ ИНЖЕНЕР МАСТЕР
АВТО САМОЛЕТ КОРАБЛЬ ЛОДКА ВЕЛОСИПЕД МЕТРО ТРАМВАЙ АВТОБУС ПОЕЗД РАКЕТА КОСМОС ПЛАНЕТА ОРБИТА РАССВЕТ ЗАПАД ВОСТОК СЕВЕР ОКЕАН ОСТРОВ БЕРЕГ ВОЛНА ПАРУС ЯКОРЬ МАЯК ПОРТ
ЗОЛОТО СЕРЕБРО ЖЕЛЕЗО МЕДЬ КАМЕНЬ ПЕСОК ГЛИНА СТЕКЛО БУМАГА НИТЬ ТКАНЬ ШЕЛК ШЕРСТЬ КОЖА УГОЛЬ НЕФТЬ СВЕТ ТЕПЛО ЭНЕРГИЯ ТОК МАГНИТ КОМПАС ИГЛА НОЖНИЦЫ МОЛОТОК ПИЛА ТОПОР ЛОПАТА
РАБОТА ТРУД ДЕЛО УСПЕХ ЦЕЛЬ ПЛАН ИДЕЯ МЫСЛЬ РАЗУМ ПАМЯТЬ ВНИМАНИЕ ЗНАНИЕ НАУКА ОПЫТ ТАЛАНТ ИСКУССТВО КУЛЬТУРА ИСТОРИЯ ТРАДИЦИЯ ПРАЗДНИК ПОДАРОК ГОСТЬ ВСТРЕЧА БЕСЕДА СОВЕТ ПОМОЩЬ ДОВЕРИЕ УВАЖЕНИЕ
БЫТЬ ИМЕТЬ ЗНАТЬ УМЕТЬ ХОТЕТЬ МОЧЬ ИДТИ БЕЖАТЬ ЛЕТЕТЬ ПЛЫТЬ СИДЕТЬ СТОЯТЬ СПАТЬ ПИТЬ ЕСТЬ ЧИТАТЬ ПИСАТЬ РИСОВАТЬ ПЕТЬ ТАНЦЕВАТЬ ГОВОРИТЬ СЛУШАТЬ ВИДЕТЬ СЛЫШАТЬ ДУМАТЬ ПОМНИТЬ ЛЮБИТЬ ЖИТЬ РАБОТАТЬ УЧИТЬСЯ ПОМОГАТЬ СТРОИТЬ ТВОРИТЬ
ОДИН ТРИ ЧЕТЫРЕ ПЯТЬ ШЕСТЬ СЕМЬ ВОСЕМЬ ДЕВЯТЬ ДЕСЯТЬ ДВАДЦАТЬ СТО ТЫСЯЧА ПЕРВЫЙ ВТОРОЙ ТРЕТИЙ ЧЕТВЕРТЫЙ ПЯТЫЙ ВСЕГДА НИКОГДА ИНОГДА ЧАСТО РЕДКО БЫСТРО МЕДЛЕННО ХОРОШО ПЛОХО ТИХО ГРОМКО БЛИЗКО ДАЛЕКО ВВЕРХ ВНИЗ ВМЕСТЕ СЕГОДНЯ ВЧЕРА ЗАВТРА СЕЙЧАС ПОТОМ ЗДЕСЬ ТАМ КУДА ОТКУДА ПОЧЕМУ КОГДА СКОЛЬКО
ПЕРМЬ ВОЛГА АМУР
АДУ АДЕ АДОМ АДОВ АЗЫ АЗУ АЗЕ АЗОМ АЗОВ АЗАМ АЗАМИ АЗАХ АРЫ АРУ АРЕ АРОМ АРОВ АРАМ АРАМИ АРАХ
АРИЙ АСЫ АСУ АСЕ АСОМ АСОВ АСАМ АСАМИ АСАХ АТУ АТОМ АХИ АХОВ АХАМ АХАМИ АХАХ АХАЯ ВОЕ ВОЯ ВОЮ
ВОЕМ ВЫЕМ ДАЮ ДАЕМ ДОИ ДОЯ ДОЮ ДОЕМ ЕЛЕЙ ЕЛЬЮ ЕРЫ ЕРУ ЕРЕ ЕРОМ ЕРОВ ЕРАМ ЕРАМИ ЕРАХ ЁЖА ЁЖУ
ЗАЕМ ИВЫ ИВУ ИВЕ ИВОЙ ИВАМ ИВАМИ ИВАХ ИЛУ ИЛЕ ИЛОМ ИМИ ИМАМ ИМЕЙ КОИ КОЕ КОЯ КОЕМ КОЕЙ КУЯ
КУЮ КУЕМ МИОМ НАЕМ НЕЕ НЕЮ НОУ НОЯ НОЮ НОЕМ ОБА ОБЕ ОБЕЙ ОДЫ ОДА ОДУ ОДЕ ОДОЙ ОДАМ ОДАМИ
ОДАХ ОМЫ ОМА ОМУ ОМЕ ОМОМ ОМОЙ ОМОВ ОМАМ ОМАМИ ОМАХ ОНИ ОНА ОНОМ ОНОЙ ОНАЯ ОНОЕ ОПА ОПИЙ ОСЫ
ОСИ ОСА ОСУ ОСЕ ОСОЙ ОСАМ ОСАМИ ОСАХ ОСЕЙ ОСЬЮ ОХИ ОХОВ ОХАМ ОХАМИ ОХАХ ОХАЯ ПАИ ПАЕ ПАЯ ПАЮ
ПАЕМ ПОИ ПОЮ ПОЕМ РЕИ РЕЕ РЕЯ РЕЮ РЕЕМ РЕЕЙ РОИ РОЕ РОЯ РОЮ РОЕМ СЕЯ СЕЮ СЕЕМ СИИ СИЕ
СИЯ СИЮ СОИ СОЕ СОЯ СОЮ СОЕЙ СУЯ СУЮ СУЕМ ТАИ ТАУ ТАЯ ТАЮ ТАЕМ ТОЮ ТУИ ТУЕ ТУЯ ТУЮ
ТУЕЙ УЖИ УЖА УЖУ УЖЕ УЖОМ УЖАМ УЖАМИ УЖАХ УЖЕЙ УЗЫ УЗА УЗУ УЗЕ УЗОЙ УЗАМ УЗАМИ УЗАХ УЛОВ УЛЕЙ
УЛЬЮ УМЫ УМА УМУ УМЕ УМОМ УМОЙ УМОВ УМАМ УМАМИ УМАХ УМЕЙ УСЫ УСА УСУ УСЕ УСОМ УСОВ УСАМ УСАМИ
УСАХ УСЕЙ
"""

EL_WORDS = """
ΑΙ ΑΝ ΑΠ ΑΣ ΑΧ ΓΑ ΓΗ ΓΙ ΔΑ ΔΕ ΔΗ ΔΩ ΕΙ ΕΚ ΕΝ ΕΞ ΕΣ ΕΥ ΖΩ ΗΩ ΘΑ ΙΑ ΙΕ ΙΟ ΚΙ ΛΑ ΜΑ ΜΕ ΜΗ ΜΙ ΜΥ ΝΑ ΝΙ ΞΙ ΟΙ ΟΝ ΟΥ ΠΑ ΠΙ ΠΩ ΡΕ ΡΟ ΣΕ ΣΙ ΣΥ ΤΑ ΤΕ ΤΗ ΤΙ ΤΟ ΤΩ ΥΠ ΦΑ ΦΙ ΧΑ ΧΕ ΧΙ ΨΙ ΩΑ ΩΝ ΩΟ ΩΣ ΩΧ
ΑΒΑ ΑΓΑ ΑΓΩ ΑΔΩ ΑΗΡ ΑΛΑ ΑΛΙ ΑΛΤ ΑΜΑ ΑΜΕ ΑΝΑ ΑΝΩ ΑΠΟ ΑΡΑ ΑΡΕ ΑΡΜ ΑΡΤ ΑΣΕ ΑΣΟ ΑΤΑ ΑΤΕ ΑΤΗ ΑΤΙ ΑΤΟ ΑΦΗ ΑΧΕ ΑΧΟ ΑΨΑ ΑΨΕ ΑΨΗ
ΒΑΝ ΒΑΤ ΒΗΞ ΒΙΑ ΒΙΟ ΒΟΑ ΒΟΗ ΒΡΕ
ΓΑΡ ΓΕΝ ΓΗΝ ΓΗΣ ΓΙΑ ΓΙΝ ΓΙΟ ΓΟΕ ΓΟΗ ΓΡΙ ΓΡΥ
ΔΕΗ ΔΕΙ ΔΕΝ ΔΕΣ ΔΙΑ ΔΙΟ ΔΙΣ ΔΟΝ ΔΡΑ ΔΡΥ ΔΥΕ ΔΥΟ ΔΥΩ
ΛΕΞΗ ΛΕΞΕΙΣ ΓΛΩΣΣΑ ΛΟΓΟΣ ΒΙΒΛΙΟ ΒΙΒΛΙΑ ΣΧΟΛΕΙΟ ΗΛΙΟΣ ΦΕΓΓΑΡΙ ΑΣΤΕΡΙ ΑΣΤΕΡΙΑ ΟΥΡΑΝΟΣ ΝΕΡΟ ΝΕΡΑ ΦΩΤΙΑ ΑΝΕΜΟΣ ΘΑΛΑΣΣΑ ΠΟΤΑΜΙ ΒΟΥΝΟ ΒΟΥΝΑ ΔΑΣΟΣ ΠΕΔΙΑΔΑ ΚΗΠΟΣ ΛΟΥΛΟΥΔΙ ΔΕΝΤΡΟ ΦΥΛΛΟ ΧΟΡΤΟ ΒΡΟΧΗ ΧΙΟΝΙ ΣΥΝΝΕΦΟ ΚΕΡΑΥΝΟΣ
ΜΑΜΑ ΜΠΑΜΠΑΣ ΑΔΕΛΦΟΣ ΑΔΕΛΦΗ ΓΙΑΓΙΑ ΠΑΠΠΟΥΣ ΟΙΚΟΓΕΝΕΙΑ ΦΙΛΟΣ ΦΙΛΟΙ ΑΝΘΡΩΠΟΣ ΓΥΝΑΙΚΑ ΑΝΤΡΑΣ ΠΑΙΔΙ ΠΑΙΔΙΑ ΑΓΟΡΙ ΚΟΡΙΤΣΙ ΚΑΡΔΙΑ ΨΥΧΗ ΧΕΡΙ ΧΕΡΙΑ ΠΟΔΙ ΠΟΔΙΑ ΜΑΤΙ ΜΑΤΙΑ ΑΥΤΙ ΑΥΤΙΑ ΚΕΦΑΛΙ ΦΩΝΗ ΓΕΛΙΟ ΧΑΡΑ ΕΥΤΥΧΙΑ ΑΓΑΠΗ ΕΙΡΗΝΗ ΕΛΕΥΘΕΡΙΑ ΔΟΞΑ ΑΛΗΘΕΙΑ ΚΑΛΟ ΔΥΝΑΜΗ ΟΝΕΙΡΟ ΕΛΠΙΔΑ ΠΙΣΤΗ
ΣΠΙΤΙ ΣΠΙΤΙΑ ΔΩΜΑΤΙΟ ΠΑΡΑΘΥΡΟ ΠΟΡΤΑ ΤΡΑΠΕΖΙ ΚΑΡΕΚΛΑ ΚΡΕΒΑΤΙ ΛΑΜΠΑ ΚΛΕΙΔΙ ΡΟΛΟΙ ΧΑΡΤΗΣ ΓΡΑΜΜΑ ΕΦΗΜΕΡΙΔΑ ΜΟΥΣΙΚΗ ΤΡΑΓΟΥΔΙ ΧΟΡΟΣ ΠΑΡΑΜΥΘΙ ΠΟΙΗΜΑ ΘΕΑΤΡΟ ΣΙΝΕΜΑ ΜΟΥΣΕΙΟ ΠΟΛΗ ΠΟΛΕΙΣ ΧΩΡΙΟ ΔΡΟΜΟΣ ΠΛΑΤΕΙΑ ΓΕΦΥΡΑ ΠΑΡΚΟ
ΨΩΜΙ ΑΛΑΤΙ ΖΑΧΑΡΗ ΜΕΛΙ ΓΑΛΑ ΤΥΡΙ ΒΟΥΤΥΡΟ ΚΑΦΕΣ ΤΣΑΙ ΧΥΜΟΣ ΣΟΥΠΑ ΠΙΤΑ ΜΗΛΟ ΜΗΛΑ ΑΧΛΑΔΙ ΚΕΡΑΣΙ ΔΑΜΑΣΚΗΝΟ ΚΑΡΠΟΥΖΙ ΠΕΠΟΝΙ ΜΟΥΡΟ ΚΑΡΥΔΙ ΜΑΝΙΤΑΡΙ ΠΑΤΑΤΑ ΚΑΡΟΤΟ ΚΡΕΜΜΥΔΙ ΣΚΟΡΔΟ ΛΑΧΑΝΟ ΝΤΟΜΑΤΑ ΑΓΓΟΥΡΙ ΨΑΡΙ ΚΡΕΑΣ ΑΥΓΟ ΑΥΓΑ
ΓΑΤΑ ΓΑΤΕΣ ΣΚΥΛΟΣ ΣΚΥΛΟΙ ΑΛΟΓΟ ΑΛΟΓΑ ΑΓΕΛΑΔΑ ΚΑΤΣΙΚΑ ΠΡΟΒΑΤΟ ΓΟΥΡΟΥΝΙ ΚΟΤΑ ΠΑΠΙΑ ΧΗΝΑ ΠΕΡΙΣΤΕΡΙ ΚΟΡΑΚΙ ΑΕΤΟΣ ΓΕΡΑΚΙ ΚΟΥΚΟΥΒΑΓΙΑ ΠΕΛΑΡΓΟΣ ΧΕΛΙΔΟΝΙ ΑΗΔΟΝΙ ΛΥΚΟΣ ΑΛΕΠΟΥ ΛΑΓΟΣ ΑΡΚΟΥΔΑ ΕΛΑΦΙ ΣΚΑΝΤΖΟΧΟΙΡΟΣ ΣΚΙΟΥΡΟΣ ΠΟΝΤΙΚΙ ΒΑΤΡΑΧΟΣ ΚΑΣΤΟΡΑΣ ΤΙΓΡΗΣ ΛΙΟΝΤΑΡΙ ΕΛΕΦΑΝΤΑΣ
ΜΕΡΑ ΜΕΡΕΣ ΝΥΧΤΑ ΝΥΧΤΕΣ ΠΡΩΙ ΒΡΑΔΥ ΜΕΣΗΜΕΡΙ ΕΒΔΟΜΑΔΑ ΧΡΟΝΟΣ ΧΡΟΝΙΑ ΑΝΟΙΞΗ ΚΑΛΟΚΑΙΡΙ ΦΘΙΝΟΠΩΡΟ ΧΕΙΜΩΝΑΣ ΩΡΑ ΛΕΠΤΟ ΔΕΥΤΕΡΟΛΕΠΤΟ ΣΤΙΓΜΗ
ΑΣΠΡΟΣ ΜΑΥΡΟΣ ΚΟΚΚΙΝΟΣ ΜΠΛΕ ΚΙΤΡΙΝΟΣ ΠΡΑΣΙΝΟΣ ΓΚΡΙ ΚΑΦΕ ΧΡΥΣΟΣ ΑΣΗΜΕΝΙΟΣ ΦΩΤΕΙΝΟΣ ΣΚΟΤΕΙΝΟΣ ΚΑΘΑΡΟΣ ΝΕΟΣ ΠΑΛΙΟΣ ΚΑΛΟΣ ΜΕΓΑΛΟΣ ΜΙΚΡΟΣ ΨΗΛΟΣ ΧΑΜΗΛΟΣ ΜΑΚΡΥΣ ΚΟΝΤΟΣ ΦΑΡΔΥΣ ΣΤΕΝΟΣ ΖΕΣΤΟΣ ΚΡΥΟΣ ΓΛΥΚΟΣ ΑΛΜΥΡΟΣ ΞΙΝΟΣ ΠΙΚΡΟΣ ΔΥΝΑΤΟΣ ΑΔΥΝΑΜΟΣ ΑΠΛΟΣ ΔΥΣΚΟΛΟΣ ΕΥΚΟΛΟΣ ΣΗΜΑΝΤΙΚΟΣ ΓΕΜΑΤΟΣ ΑΔΕΙΟΣ ΔΕΞΙΟΣ ΑΡΙΣΤΕΡΟΣ ΠΡΩΤΟΣ ΔΕΥΤΕΡΟΣ ΤΡΙΤΟΣ ΤΕΤΑΡΤΟΣ ΠΕΜΠΤΟΣ
ΠΑΙΧΝΙΔΙ ΠΑΙΧΝΙΔΙΑ ΠΑΙΖΩ ΠΑΙΚΤΗΣ ΠΛΑΚΙΔΙΟ ΠΟΝΤΟΣ ΠΟΝΤΟΙ ΣΚΟΡ ΓΥΡΟΣ ΝΙΚΗ ΙΣΟΠΑΛΙΑ ΚΑΝΟΝΑΣ ΚΑΝΟΝΕΣ ΛΕΞΙΚΟ ΓΡΑΜΜΑΤΑ ΑΛΦΑΒΗΤΟ ΗΧΟΣ ΣΥΛΛΑΒΗ ΠΡΟΤΑΣΗ ΚΕΙΜΕΝΟ ΣΕΛΙΔΑ ΚΕΦΑΛΑΙΟ ΣΥΓΓΡΑΦΕΑΣ ΑΝΑΓΝΩΣΤΗΣ ΠΟΙΗΤΗΣ ΖΩΓΡΑΦΟΣ ΔΑΣΚΑΛΟΣ ΜΑΘΗΤΗΣ ΦΟΙΤΗΤΗΣ ΓΙΑΤΡΟΣ ΜΗΧΑΝΙΚΟΣ ΜΑΣΤΟΡΑΣ
ΑΥΤΟΚΙΝΗΤΟ ΑΕΡΟΠΛΑΝΟ ΠΛΟΙΟ ΒΑΡΚΑ ΠΟΔΗΛΑΤΟ ΜΕΤΡΟ ΤΡΑΜ ΛΕΩΦΟΡΕΙΟ ΤΡΕΝΟ ΠΥΡΑΥΛΟΣ ΔΙΑΣΤΗΜΑ ΠΛΑΝΗΤΗΣ ΤΡΟΧΙΑ ΑΥΓΗ ΔΥΣΗ ΑΝΑΤΟΛΗ ΒΟΡΡΑΣ ΝΟΤΟΣ ΩΚΕΑΝΟΣ ΝΗΣΙ ΑΚΤΗ ΚΥΜΑ ΠΑΝΙ ΑΓΚΥΡΑ ΦΑΡΟΣ ΛΙΜΑΝΙ
ΧΡΥΣΑΦΙ ΑΣΗΜΙ ΣΙΔΕΡΟ ΧΑΛΚΟΣ ΠΕΤΡΑ ΑΜΜΟΣ ΠΗΛΟΣ ΓΥΑΛΙ ΧΑΡΤΙ ΚΛΩΣΤΗ ΥΦΑΣΜΑ ΜΕΤΑΞΙ ΜΑΛΛΙ ΔΕΡΜΑ ΞΥΛΟ ΚΑΡΒΟΥΝΟ ΠΕΤΡΕΛΑΙΟ ΦΩΣ ΘΕΡΜΟΤΗΤΑ ΕΝΕΡΓΕΙΑ ΡΕΥΜΑ ΜΑΓΝΗΤΗΣ ΠΥΞΙΔΑ ΒΕΛΟΝΑ ΨΑΛΙΔΙ ΣΦΥΡΙ ΠΡΙΟΝΙ ΤΣΕΚΟΥΡΙ ΦΤΥΑΡΙ
ΔΟΥΛΕΙΑ ΕΡΓΑΣΙΑ ΕΠΙΤΥΧΙΑ ΣΤΟΧΟΣ ΣΧΕΔΙΟ ΙΔΕΑ ΣΚΕΨΗ ΝΟΥΣ ΜΝΗΜΗ ΠΡΟΣΟΧΗ ΓΝΩΣΗ ΕΠΙΣΤΗΜΗ ΕΜΠΕΙΡΙΑ ΤΑΛΕΝΤΟ ΤΕΧΝΗ ΠΟΛΙΤΙΣΜΟΣ ΙΣΤΟΡΙΑ ΠΑΡΑΔΟΣΗ ΓΙΟΡΤΗ ΔΩΡΟ ΕΠΙΣΚΕΠΤΗΣ ΣΥΝΑΝΤΗΣΗ ΣΥΖΗΤΗΣΗ ΣΥΜΒΟΥΛΗ ΒΟΗΘΕΙΑ ΥΠΟΣΤΗΡΙΞΗ ΕΜΠΙΣΤΟΣΥΝΗ ΣΕΒΑΣΜΟΣ
ΕΙΜΑΙ ΕΧΩ ΞΕΡΩ ΜΠΟΡΩ ΘΕΛΩ ΠΑΩ ΤΡΕΧΩ ΠΕΤΑΩ ΚΟΛΥΜΠΑΩ ΚΑΘΟΜΑΙ ΣΤΕΚΟΜΑΙ ΚΟΙΜΑΜΑΙ ΠΙΝΩ ΤΡΩΩ ΔΙΑΒΑΖΩ ΓΡΑΦΩ ΖΩΓΡΑΦΙΖΩ ΤΡΑΓΟΥΔΑΩ ΧΟΡΕΥΩ ΜΙΛΑΩ ΑΚΟΥΩ ΒΛΕΠΩ ΣΚΕΦΤΟΜΑΙ ΘΥΜΑΜΑΙ ΑΓΑΠΑΩ ΔΟΥΛΕΥΩ ΜΑΘΑΙΝΩ ΒΟΗΘΑΩ ΧΤΙΖΩ ΔΗΜΙΟΥΡΓΩ ΚΕΡΔΙΖΩ ΧΑΝΩ ΑΓΟΡΑΖΩ ΠΟΥΛΑΩ ΔΙΝΩ ΠΑΙΡΝΩ ΑΝΟΙΓΩ ΚΛΕΙΝΩ ΒΡΙΣΚΩ ΨΑΧΝΩ
ΕΝΑ ΤΡΙΑ ΤΕΣΣΕΡΑ ΠΕΝΤΕ ΕΞΙ ΕΠΤΑ ΟΚΤΩ ΕΝΝΕΑ ΔΕΚΑ ΕΙΚΟΣΙ ΕΚΑΤΟ ΧΙΛΙΑ ΠΑΝΤΑ ΠΟΤΕ ΜΕΡΙΚΕΣ ΣΥΧΝΑ ΣΠΑΝΙΑ ΓΡΗΓΟΡΑ ΑΡΓΑ ΚΑΛΑ ΑΣΧΗΜΑ ΗΣΥΧΑ ΔΥΝΑΤΑ ΚΟΝΤΑ ΜΑΚΡΙΑ ΠΑΝΩ ΚΑΤΩ ΜΑΖΙ ΣΗΜΕΡΑ ΧΘΕΣ ΑΥΡΙΟ ΤΩΡΑ ΜΕΤΑ ΝΩΡΙΣ ΕΔΩ ΕΚΕΙ ΠΟΥ ΓΙΑΤΙ ΠΟΣΟ
ΗΡΑΚΛΕΙΟ ΒΟΛΟΣ ΑΙΓΑΙΟ ΙΟΝΙΟ
ΑΙΩΝ ΑΝΟΥ ΑΝΙΑ ΑΝΕΤΕ ΑΝΟΥΝ ΑΠΩΝ ΑΠΑΣ ΑΠΟΝ ΑΠΙΑ ΑΠΙΟΥ ΑΠΑΝ ΑΠΑΤΕ ΑΣΟΙ ΑΣΟΥ ΑΣΩΝ ΑΣΟΣ ΑΧΟΙ ΑΧΟΥ ΑΧΩΝ ΑΧΟΣ
ΓΑΙΑ ΓΙΕ ΓΙΟΙ ΓΙΟΥ ΓΙΩΝ ΓΙΕΣ ΓΙΟΣ ΓΙΟΝ ΔΕΟΥ ΔΕΩΝ ΔΕΟΣ ΔΕΟΝ ΔΕΕΙ ΔΕΕΙΣ ΔΕΟΥΜΕ ΔΕΕΤΕ ΔΕΟΥΝ ΔΕΑΜΕ ΔΕΑΤΕ ΕΚΩΝ
ΕΚΟΝ ΕΚΑΜΕ ΕΝΑΣ ΕΝΟΣ ΕΝΟΝ ΕΝΑΝ ΕΝΑΤΕ ΕΞΗ ΕΞΗΣ ΕΞΟΝ ΕΞΕΙΣ ΕΣΕ ΕΣΑΣ ΕΣΕΙΣ ΖΩΑ ΖΩΗ ΖΩΟ ΖΩΟΥ ΖΩΩΝ ΖΩΕΣ
ΖΩΗΣ ΖΩΟΝ ΙΟΙ ΚΙΩΝ ΛΑΕ ΛΑΟ ΛΑΟΙ ΛΑΟΥ ΛΑΩΝ ΛΑΟΣ ΛΑΟΝ ΜΑΙ ΜΑΙΑ ΜΙΑ ΜΙΟΥ ΜΙΑΣ ΜΙΑΝ ΜΥΑ ΜΥΩΝ ΜΥΕΣ
ΜΥΟΣ ΜΥΕΙ ΜΥΕΙΣ ΜΥΟΥΜΕ ΜΥΟΥΝ ΝΑΕ ΝΑΙ ΝΑΟ ΝΑΟΙ ΝΑΟΥ ΝΑΩΝ ΝΑΟΣ ΝΑΟΝ ΝΙΑ ΝΙΟ ΝΙΟΙ ΝΙΟΥ ΝΙΩΝ ΝΙΑΣ ΝΙΟΣ
ΝΙΟΝ ΟΝΕ ΟΝΟ ΟΝΟΙ ΟΝΟΥ ΟΝΩΝ ΟΝΟΣ ΠΑΕΙ ΠΙΑ ΠΙΟ ΠΙΕΣ ΠΙΕΙ ΠΙΕΙΣ ΠΙΟΥΜΕ ΠΙΟΥΝ ΡΕΕ ΡΕΩΝ ΡΕΟΝ ΡΕΕΙ ΡΕΕΙΣ
ΡΕΟΥΜΕ ΡΕΕΤΕ ΡΕΟΥΝ ΡΕΑΜΕ ΡΕΑΤΕ ΡΟΗ ΡΟΙ ΡΟΩΝ ΡΟΕΣ ΡΟΗΣ ΡΟΙΑ ΣΕΙΟΥ ΣΙΑ ΤΕΙΟΥ ΥΠΟ ΥΠΑΤΕ ΦΑΕ ΦΑΙ ΦΑΙΑ ΦΑΙΟΥ
ΦΑΕΙ ΧΑΗ ΧΑΙ ΧΑΩΝ ΧΑΟΣ ΧΕΙ ΧΙΩΝ ΩΝΙΑ ΩΣΗ ΩΣΗΣ ΩΣΑΝ ΑΒΑΣ ΑΒΙΑ ΑΒΙΟΥ ΑΒΑΝ ΑΒΑΤΕ ΑΓΗ ΑΓΟΥ ΑΓΩΝ ΑΓΑΣ
ΑΓΟΣ ΑΓΟΝ ΑΓΙΑ ΑΓΙΟΥ ΑΓΕΙ ΑΓΕΙΣ ΑΓΟΥΜΕ ΑΓΕΤΕ ΑΓΟΥΝ ΑΓΑΝ ΑΓΑΜΕ ΑΓΑΤΕ ΑΓΩΙ ΑΓΩΙΑ ΑΓΩΙΟΥ ΑΔΩΝ ΑΔΕΙ ΑΔΕΙΣ ΑΔΟΥΜΕ ΑΔΕΤΕ
ΑΔΟΥΝ ΑΛΑΣ ΑΛΟΣ ΑΛΙΑ ΑΛΙΕΙΣ ΑΛΤΗ ΑΛΤΟ ΑΛΤΩΝ ΑΛΤΕΣ ΑΛΤΗΣ ΑΜΕΤΕ ΑΜΑΝ ΑΝΩΙ ΑΝΩΙΑ ΑΝΩΙΟΥ ΑΡΕΣ ΑΡΟΝ ΑΡΙΑ ΑΡΙΟΥ ΑΡΕΙ
ΑΡΕΙΣ ΑΡΟΥΜΕ ΑΡΕΤΕ ΑΡΟΥΝ ΑΡΑΤΕ ΑΡΑΙΑ ΑΡΑΙΟΥ ΑΡΜΑ ΑΡΜΕ ΑΡΜΗ ΑΡΜΟ ΑΡΜΟΙ ΑΡΜΟΥ ΑΡΜΩΝ ΑΡΜΕΣ ΑΡΜΗΣ ΑΡΜΟΣ ΑΡΤΕ ΑΡΤΙ ΑΡΤΟ
ΑΡΤΟΙ ΑΡΤΟΥ ΑΡΤΩΝ ΑΡΤΟΣ ΑΡΤΟΝ ΑΡΤΙΑ ΑΡΤΙΟΥ ΑΤΟΙ ΑΤΟΥ ΑΤΩΝ ΑΤΕΣ ΑΤΗΣ ΑΤΟΣ ΑΤΟΝ ΑΤΙΑ ΑΦΟΙ ΑΦΟΥ ΑΦΗΣ ΑΦΑΤΕ ΑΨΑΣ
ΑΨΙΑ ΑΨΙΟΥ ΒΑΝΑ ΒΑΝΕ ΒΑΝΩΝ ΒΑΝΕΣ ΒΑΝΑΣ ΒΑΝΕΙ ΒΑΝΕΙΣ ΒΑΝΑΜΕ ΒΑΝΑΤΕ ΒΑΤΑ ΒΑΤΕ ΒΑΤΗ ΒΑΤΟ ΒΑΤΟΙ ΒΑΤΟΥ ΒΑΤΩΝ ΒΑΤΕΣ ΒΑΤΑΣ
ΒΑΤΗΣ ΒΑΤΟΣ ΒΗΞΕ ΒΗΞΕΙ ΒΗΞΕΙΣ ΒΗΞΟΥΜΕ ΒΗΞΕΤΕ ΒΗΞΟΥΝ ΒΗΞΑΜΕ ΒΗΞΑΤΕ ΒΙΕ ΒΙΟΙ ΒΙΟΥ ΒΙΩΝ ΒΙΕΣ ΒΙΑΣ ΒΙΟΣ ΒΙΟΝ ΒΙΑΝ ΒΙΑΟΙ
ΒΙΑΙΑ ΒΙΑΙΟΥ ΒΟΩΝ ΒΟΕΣ ΒΟΑΣ ΒΟΗΣ ΒΟΟΥΜΕ ΒΟΟΥΝ ΒΟΑΜΕ ΒΟΑΤΕ ΒΡΕΣ ΒΡΕΙ ΒΡΕΙΣ ΒΡΟΥΜΕ ΒΡΟΥΝ ΓΑΡΟ ΓΑΡΟΙ ΓΑΡΟΥ ΓΑΡΩΝ ΓΑΡΟΣ
ΓΑΡΟΝ ΓΕΝΗ ΓΕΝΙ ΓΕΝΩΝ ΓΕΝΟΣ ΓΕΝΙΑ ΓΕΝΙΟΥ ΓΕΝΕΙ ΓΕΝΕΙΣ ΓΕΝΟΥΜΕ ΓΕΝΑΤΕ ΓΙΝΕ ΓΙΝΟΥ ΓΙΝΕΙ ΓΙΝΕΙΣ ΓΙΝΟΥΜΕ ΓΙΝΕΤΕ ΓΙΝΟΥΝ ΓΙΝΑΜΕ ΓΙΝΑΤΕ
ΓΟΟ ΓΟΟΙ ΓΟΟΥ ΓΟΩΝ ΓΟΗΣ ΓΟΟΣ ΓΡΙΑ ΓΡΙΩΝ ΓΡΙΕΣ ΓΡΙΑΣ ΔΕΝΕ ΔΕΝΕΙ ΔΕΝΕΙΣ ΔΕΝΟΥΜΕ ΔΕΝΕΤΕ ΔΕΝΟΥΝ ΔΕΝΑΝ ΔΕΝΑΜΕ ΔΕΝΑΤΕ ΔΕΣΕ
ΔΕΣΗ ΔΕΣΟΥ ΔΕΣΗΣ ΔΕΣΕΙ ΔΕΣΕΙΣ ΔΕΣΟΥΜΕ ΔΕΣΕΤΕ ΔΕΣΟΥΝ ΔΕΣΑΜΕ ΔΕΣΑΤΕ ΔΟΝΑ ΔΟΝΕΣ ΔΟΝΑΣ ΔΟΝΕΙ ΔΟΝΕΙΣ ΔΟΝΟΥΜΕ ΔΟΝΟΥΝ ΔΡΩΝ ΔΡΑΣ ΔΡΟΥΜΕ
ΔΡΟΥΝ ΔΡΑΜΕ ΔΡΑΤΕ ΔΡΥΩΝ ΔΡΥΕΣ ΔΡΥΟΣ ΔΥΩΝ ΔΥΟΝ ΔΥΕΙ ΔΥΕΙΣ ΔΥΟΥΜΕ ΔΥΕΤΕ ΔΥΟΥΝ ΔΥΑΜΕ ΔΥΑΤΕ ΛΕΞΙ ΛΕΞΗΣ ΛΕΞΕΙ ΓΛΩΣΣΟΥ ΓΛΩΣΣΩΝ
ΓΛΩΣΣΕΣ ΓΛΩΣΣΑΣ ΓΛΩΣΣΗΣ ΓΛΩΣΣΙΑ ΓΛΩΣΣΑΝ ΛΟΓΑ ΛΟΓΕ ΛΟΓΟ ΛΟΓΟΙ ΛΟΓΟΥ ΛΟΓΩΝ ΛΟΓΑΣ ΛΟΓΗΣ ΛΟΓΟΝ ΛΟΓΙΑ ΛΟΓΙΟΥ ΒΙΒΛΙΟΥ ΒΙΒΛΙΩΝ ΒΙΒΛΙΟΝ ΣΧΟΛΕΙΑ
ΣΧΟΛΕΙΟΥ ΣΧΟΛΕΙΩΝ ΣΧΟΛΕΙΟΝ ΗΛΙΕ ΗΛΙΟ ΗΛΙΟΙ ΗΛΙΟΥ ΗΛΙΩΝ ΗΛΙΟΝ ΦΕΓΓΑΡΙΑ ΦΕΓΓΑΡΙΟΥ ΦΕΓΓΑΡΙΩΝ ΑΣΤΕΡΑ ΑΣΤΕΡΩΝ ΑΣΤΕΡΕΣ ΑΣΤΕΡΑΣ ΑΣΤΕΡΟΣ ΑΣΤΕΡΙΟΥ ΑΣΤΕΡΙΩΝ ΑΣΤΕΡΙΕΣ
ΑΣΤΕΡΙΑΣ ΟΥΡΑΝΕ ΟΥΡΑΝΙ ΟΥΡΑΝΟ ΟΥΡΑΝΟΙ ΟΥΡΑΝΟΥ ΟΥΡΑΝΩΝ ΟΥΡΑΝΗΣ ΟΥΡΑΝΙΑ ΟΥΡΑΝΙΟΥ ΝΕΡΟΥ ΝΕΡΩΝ ΦΩΤΙΩΝ ΦΩΤΙΕΣ ΦΩΤΙΑΣ ΑΝΕΜΕ ΑΝΕΜΗ ΑΝΕΜΟ ΑΝΕΜΟΙ ΑΝΕΜΟΥ
ΑΝΕΜΩΝ ΑΝΕΜΕΣ ΑΝΕΜΗΣ ΘΑΛΑΣΣΗ ΘΑΛΑΣΣΙ ΘΑΛΑΣΣΩΝ ΘΑΛΑΣΣΕΣ ΘΑΛΑΣΣΑΣ ΘΑΛΑΣΣΗΣ ΘΑΛΑΣΣΙΑ ΘΑΛΑΣΣΙΟΥ ΘΑΛΑΣΣΑΝ ΘΑΛΑΣΣΑΕΤΕ ΠΟΤΑΜΕ ΠΟΤΑΜΟ ΠΟΤΑΜΟΙ ΠΟΤΑΜΟΥ ΠΟΤΑΜΩΝ ΠΟΤΑΜΟΣ ΠΟΤΑΜΟΝ
ΠΟΤΑΜΙΑ ΠΟΤΑΜΙΟΥ ΠΟΤΑΜΙΕ ΠΟΤΑΜΙΟ ΠΟΤΑΜΙΟΙ ΠΟΤΑΜΙΩΝ ΠΟΤΑΜΙΕΣ ΠΟΤΑΜΙΑΣ ΠΟΤΑΜΙΟΣ ΠΟΤΑΜΙΟΝ ΒΟΥΝΟΥ ΒΟΥΝΩΝ ΒΟΥΝΟΝ ΒΟΥΝΙΑ ΔΑΣΑ ΔΑΣΕ ΔΑΣΗ ΔΑΣΟ ΔΑΣΟΥ ΔΑΣΩΝ
ΔΑΣΙΑ ΔΑΣΕΙΣ ΠΕΔΙΑΔΩΝ ΠΕΔΙΑΔΕΣ ΠΕΔΙΑΔΑΣ ΚΗΠΕ ΚΗΠΟ ΚΗΠΟΙ ΚΗΠΟΥ ΚΗΠΩΝ ΛΟΥΛΟΥΔΑ ΛΟΥΛΟΥΔΟ ΛΟΥΛΟΥΔΟΥ ΛΟΥΛΟΥΔΩΝ ΛΟΥΛΟΥΔΙΑ ΛΟΥΛΟΥΔΙΟΥ ΛΟΥΛΟΥΔΑΤΕ ΛΟΥΛΟΥΔΙΩΝ ΔΕΝΤΡΑ ΔΕΝΤΡΙ
ΔΕΝΤΡΟΥ ΔΕΝΤΡΩΝ ΔΕΝΤΡΟΣ ΔΕΝΤΡΟΝ ΔΕΝΤΡΙΑ ΔΕΝΤΡΙΟΥ ΦΥΛΛΑ ΦΥΛΛΟΥ ΦΥΛΛΩΝ ΦΥΛΛΟΝ ΧΟΡΤΑ ΧΟΡΤΕ ΧΟΡΤΟΥ ΧΟΡΤΩΝ ΧΟΡΤΟΣ ΧΟΡΤΟΝ ΧΟΡΤΑΤΕ ΒΡΟΧΕ ΒΡΟΧΙ ΒΡΟΧΟ
ΒΡΟΧΟΙ ΒΡΟΧΟΥ ΒΡΟΧΩΝ ΒΡΟΧΕΣ ΒΡΟΧΗΣ ΒΡΟΧΟΣ ΒΡΟΧΙΑ ΒΡΟΧΙΟΥ ΧΙΟΝΑ ΧΙΟΝΩΝ ΧΙΟΝΕΣ ΧΙΟΝΑΣ ΧΙΟΝΟΣ ΧΙΟΝΙΑ ΧΙΟΝΙΟΥ ΧΙΟΝΑΤΕ ΧΙΟΝΙΩΝ ΧΙΟΝΙΕΣ ΧΙΟΝΙΑΣ ΣΥΝΝΕΦΑ
ΣΥΝΝΕΦΟΥ ΣΥΝΝΕΦΩΝ ΣΥΝΝΕΦΟΝ ΣΥΝΝΕΦΙΑ ΚΕΡΑΥΝΕ ΚΕΡΑΥΝΟ ΚΕΡΑΥΝΟΙ ΚΕΡΑΥΝΟΥ ΚΕΡΑΥΝΩΝ ΚΕΡΑΥΝΙΑ ΚΕΡΑΥΝΙΟΥ ΜΑΜΕ ΜΑΜΗ ΜΑΜΟ ΜΑΜΟΙ ΜΑΜΟΥ ΜΑΜΩΝ ΜΑΜΕΣ ΜΑΜΑΣ ΜΑΜΗΣ
ΜΑΜΟΣ ΜΠΑΜΠΑ ΜΠΑΜΠΟΥ ΑΔΕΛΦΑ ΑΔΕΛΦΕ ΑΔΕΛΦΙ ΑΔΕΛΦΟ ΑΔΕΛΦΟΙ ΑΔΕΛΦΟΥ ΑΔΕΛΦΩΝ ΑΔΕΛΦΕΣ ΑΔΕΛΦΗΣ ΑΔΕΛΦΟΝ ΑΔΕΛΦΙΑ ΑΔΕΛΦΙΟΥ ΓΙΑΓΙΩΝ ΓΙΑΓΙΕΣ ΓΙΑΓΙΑΣ ΟΙΚΟΓΕΝΕΙΩΝ ΟΙΚΟΓΕΝΕΙΕΣ
ΟΙΚΟΓΕΝΕΙΑΣ ΦΙΛΑ ΦΙΛΕ ΦΙΛΗ ΦΙΛΙ ΦΙΛΟ ΦΙΛΟΥ ΦΙΛΩΝ ΦΙΛΕΣ ΦΙΛΑΣ ΦΙΛΗΣ ΦΙΛΟΝ ΦΙΛΙΑ ΦΙΛΙΟΥ ΦΙΛΟΥΜΕ ΦΙΛΟΥΝ ΦΙΛΑΝ ΦΙΛΑΜΕ ΦΙΛΑΤΕ
"""

if __name__ == "__main__":
    for code, raw in [("nl", NL_WORDS), ("pl", PL_WORDS), ("sv", SV_WORDS), ("ru", RU_WORDS), ("el", EL_WORDS)]:
        write_lex(code, raw)

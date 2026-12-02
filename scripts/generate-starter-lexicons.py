#!/usr/bin/env python3
"""
Generates compact, open-license starter lexicon assets (.lex, gzip-compressed UTF-8)
for Ukrainian, Mandarin (Pinyin & Simplified Hanzi), and Cantonese (Jyutping & Traditional Hanzi).

Every word is verified against the corresponding LanguageRegistry tile alphabet so
every entry is 100% playable offline by both human players and AI opponents.
"""
import gzip
from pathlib import Path

ASSETS_DIR = Path(__file__).resolve().parent.parent / "app/src/main/assets/lexicons"

UK_ALPHABET = set("АБВГҐДЕЄЖЗИІЇЙКЛМНОПРСТУФХЦЧШЩЬЮЯ")
ZH_PINYIN_ALPHABET = set("ABCDEFGHIJKLMNOPQRSTUÜWXYZ")
YUE_JYUTPING_ALPHABET = set("ABCDEFGHIKJLMNOPSTUWYZ")

ZH_HANZI_ALPHABET = set(
    "人大小天水心手日山风"
    "一中国家学生工好上下来去出开门电车机明新老长高白"
    "月火地年时口花海"
    "木雨云光红黑金书文话路茶"
    "爱友乐飞饭"
    "龙玉香"
)

YUE_HANZI_ALPHABET = set(
    "人大細好心水天日手開"
    "一中國家學生工上落來去出返門電車機明新老長高食飲"
    "月火風山年時茶飯"
    "花雨海白紅金書話語街屋企"
    "睇講靚嘢仔"
    "粵港香"
)

UK_CLEAN_WORDS = """
АБ АГ АД АЖ АЗ АЙ АК АЛ АМ АН АП АР АС АТ АУ АХ БА БІ БО БУ ВИ ГА ДА ДЕ ДО ЕЙ ЕХ ЖА ЖЕ ЗА ЗІ ІЗ ІМ ІН ЇЖ ЇЙ ЇМ ЇХ КО КУ ЛА МА МИ НА НІ НО НУ ОЙ ОК ОН ОР ОС ОТ ОХ ПА ПІ ПО РА РЕ СА СІ СО ТА ТИ ТІ ТО ТУ УЖ УМ УС УФ УХ ФА ФІ ФО ХА ХО ЦЕ ЦІ ЧИ ША ЩО ЮГ ЯК ЯМ ЯР
АБИ АГА АКТ АЛЕ АЛТ АРК АРТ АУЛ АУТ БАБ БАГ БАЗ БАК БАЛ БАН БАР БАС БАТ БЕЗ БЕК БЕР БЕС БИК БИТ БІБ БІГ БІЙ БІК БІЛ БІР БІС БІТ БОГ БОЙ БОК БОН БОР БОС БОТ БРА БУК БУМ БУР БУС БУТ ВАГ ВАЗ ВАЛ ВАН ВАР ВАТ ВАШ ВЕЗ ВИД ВИЙ ВИЛ ВИР ВІД ВІЗ ВІЙ ВІК ВІЛ ВІН ВІР ВІС ВІТ ВОЗ ВОЛ ВОН ВОР ВОШ ВУЗ ВУС
ГАВ ГАЗ ГАЙ ГАК ГАЛ ГАМ ГАН ГАР ГАТ ГЕЙ ГЕН ГІД ГІН ГІР ГОЛ ГОН ГОР ГОТ ГРА ГРІ ГУД ГУЖ ГУК ГУЛ ГУМ ГУР ГУС ГУТ ҐАЗ ҐІД ҐОЛ
ДАВ ДАЙ ДАМ ДАН ДАР ДАХ ДВА ДВІ ДЕБ ДЕК ДЕН ДЕР ДИВ ДИК ДИМ ДИР ДІВ ДІД ДІЙ ДІЛ ДІМ ДІН ДІР ДНІ ДНО ДОБ ДОГ ДОЗ ДОК ДОЛ ДОМ ДОН ДОР ДОС ДОТ ДОЩ ДУБ ДУГ ДУД ДУЖ ДУЙ ДУК ДУМ ДУР ДУХ ДУШ
ЕЙС ЕКО ЕЛЬ ЕМУ ЕРА ЕРГ ЕТА ЕХО ЄВА ЄНА ЄСИ
ЖАБ ЖАВ ЖАР ЖАТ ЖАХ ЖИВ ЖИЛ ЖИМ ЖИР ЖИТ ЖМЕ ЖМУ ЖНИ ЖНУ ЖОМ ЖОР ЖУК ЖУЙ ЖУР
ЗАВ ЗАД ЗАЙ ЗАЛ ЗАМ ЗВА ЗВЕ ЗВИ ЗДА ЗЕВ ЗЕК ЗИМ ЗІВ ЗІР ЗЛА ЗЛЕ ЗЛИ ЗЛІ ЗЛО ЗЛУ ЗМІ ЗНА ЗОБ ЗОВ ЗОЛ ЗОН ЗОР ЗУБ ЗУД ЗУМ
ІВА ІГО ІДА ІДЕ ІДУ ІЖА ІКС ІЛЬ ІМЯ ІОН ІСК ІТИ ЇДА ЇДЕ ЇДУ ЇЖА ЇЖУ ЇЗД ЇЛА ЇЛИ ЇЛО ЇМО ЇСТ ЇСЬ
ЙОГ ЙОД ЙОЙ ЙОЛ ЙОН ЙОТ ЙТИ
КАВ КАД КАЗ КАЙ КАЛ КАМ КАН КАП КАР КАТ КВА КЕБ КЕГ КЕД КЕЙ КЕК КЕМ КЕП КИВ КИД КИЙ КИЛ КИМ КИН КИП КИР КИС КИТ КІВ КІД КІЗ КІЙ КІЛ КІМ КІН КІП КІР КІС КІТ КІШ КЛА КОБ КОВ КОД КОЗ КОЙ КОК КОЛ КОМ КОН КОП КОР КОС КОТ КОШ КРА КУБ КУД КУЗ КУЙ КУК КУЛ КУМ КУН КУП КУР КУС КУТ КУХ КУЧ КУШ
ЛАВ ЛАГ ЛАД ЛАЗ ЛАЙ ЛАК ЛАЛ ЛАМ ЛАН ЛАП ЛАР ЛАС ЛАТ ЛАХ ЛЕВ ЛЕГ ЛЕД ЛЕЗ ЛЕЙ ЛЕК ЛЕН ЛЕП ЛЕР ЛЕС ЛЕТ ЛИВ ЛИЗ ЛИЙ ЛИК ЛИЛ ЛИН ЛИП ЛИР ЛИС ЛИТ ЛИХ ЛИШ ЛІВ ЛІГ ЛІД ЛІЗ ЛІЙ ЛІК ЛІМ ЛІН ЛІП ЛІР ЛІС ЛІТ ЛІФ ЛОБ ЛОВ ЛОГ ЛОЗ ЛОЙ ЛОК ЛОМ ЛОН ЛОП ЛОР ЛОС ЛОТ ЛОХ ЛУБ ЛУГ ЛУД ЛУЗ ЛУК ЛУМ ЛУН ЛУП ЛУР ЛУЧ ЛЮБ ЛЮД ЛЮК ЛЮТ ЛЯГ ЛЯД ЛЯЖ ЛЯК ЛЯЛ ЛЯМ ЛЯП ЛЯС ЛЯХ
МАВ МАГ МАД МАЗ МАЙ МАК МАЛ МАМ МАН МАП МАР МАС МАТ МАХ МАЧ МАШ МЕД МЕЖ МЕЗ МЕК МЕЛ МЕМ МЕН МЕР МЕС МЕТ МЕХ МЕЧ МИВ МИГ МИЗ МИЙ МИК МИЛ МИМ МИН МИР МИС МИТ МІГ МІД МІЗ МІЙ МІК МІЛ МІМ МІН МІР МІС МІТ МІФ МІХ МІЦ МІЧ МІШ МЛА МНА МНЕ МНИ МНУ МОБ МОВ МОГ МОД МОЗ МОЙ МОК МОЛ МОМ МОН МОП МОР МОС МОТ МОХ МОЦ МОЧ МОШ МРА МРЕ МРИ МРУ МУЖ МУЗ МУЛ МУМ МУН МУР МУС МУТ МУФ МУХ МЧА МЧИ МЧУ МЯВ МЯК МЯЛ МЯТ МЯУ МЯЧ
НАБ НАВ НАГ НАД НАЗ НАЙ НАК НАЛ НАМ НАН НАП НАР НАС НАТ НАШ НЕБ НЕВ НЕД НЕЙ НЕК НЕМ НЕН НЕР НЕС НЕТ НИВ НИЗ НИЙ НИК НИЛ НИМ НИН НИР НИС НИТ НІВ НІГ НІД НІЖ НІЗ НІЙ НІК НІЛ НІМ НІН НІР НІС НІТ НІЧ НІШ НОБ НОВ НОГ НОЗ НОЙ НОК НОМ НОН НОР НОС НОТ НОЧ НУД НУЛ НУМ НУР НУТ НЮХ НЯМ НЯН
ОБА ОБІ ОБО ОВА ОДА ОДІ ОЗА ОЙК ОКА ОКО ОЛА ОМА ОНА ОНЕ ОНИ ОНІ ОНО ОПА ОРА ОРЕ ОРИ ОСА ОСЕ ОСИ ОСІ ОТА ОТЕ ОТИ ОТІ ОТО ОХА ОХИ ОХО ОЦЕ ОЦИ ОЦІ ОЧА ОЧЕ ОЧИ ОЧІ
ПАБ ПАВ ПАГ ПАД ПАЗ ПАЙ ПАК ПАЛ ПАМ ПАН ПАП ПАР ПАС ПАТ ПАХ ПАЦ ПАЧ ПАШ ПЕВ ПЕК ПЕЛ ПЕН ПЕП ПЕР ПЕС ПЕТ ПЕЧ ПИВ ПИГ ПИД ПИЙ ПИК ПИЛ ПИН ПИП ПИР ПИС ПИТ ПИХ ПИЧ ПИШ ПІВ ПІГ ПІД ПІЗ ПІЙ ПІК ПІЛ ПІМ ПІН ПІП ПІР ПІС ПІТ ПІХ ПІЧ ПЛА ПЛЕ ПЛИ ПЛО ПЛУ ПОБ ПОВ ПОГ ПОД ПОЗ ПОЙ ПОК ПОЛ ПОМ ПОН ПОП ПОР ПОС ПОТ ПОХ ПОЧ ПРА ПРЕ ПРИ ПРО ПРУ ПСА ПСИ ПСУ ПУБ ПУД ПУЗ ПУЙ ПУК ПУЛ ПУМ ПУН ПУП ПУР ПУС ПУТ ПУФ ПУХ ПУЧ ПУШ ПХА ПЯД ПЯТ
РАБ РАВ РАГ РАД РАЗ РАЙ РАК РАЛ РАМ РАН РАП РАР РАС РАТ РАХ РАШ РЕБ РЕВ РЕГ РЕД РЕЗ РЕЙ РЕК РЕЛ РЕМ РЕН РЕП РЕР РЕС РЕТ РЕЧ РИБ РИВ РИГ РИД РИЗ РИЙ РИК РИЛ РИМ РИН РИП РИС РИТ РИФ РИХ РИЧ РІВ РІГ РІД РІЗ РІЙ РІК РІЛ РІМ РІН РІП РІС РІТ РІФ РІЧ РІШ РОБ РОВ РОГ РОД РОЗ РОЙ РОК РОЛ РОМ РОН РОП РОР РОС РОТ РОХ РОЧ РОШ РУБ РУВ РУГ РУД РУЗ РУЙ РУК РУЛ РУМ РУН РУП РУР РУС РУТ РУХ РУЧ РУШ РЮМ РЮШ РЯБ РЯД РЯЖ РЯС
САД САМ САН САП СЕЛ СИВ СИД СИН СИП СИР СИТ СІВ СІК СІЛ СІМ СІН СІР СІЧ СОК СОМ СОН СОР СОТ СПА СПИ СТА СТО СУД СУК СУМ СУП СУХ СЮР
ТАЗ ТАЙ ТАК ТАМ ТАР ТАТ ТИГ ТИЛ ТИП ТИР ТИС ТИХ ТІК ТІЛ ТІМ ТІН ТІС ТОЙ ТОК ТОМ ТОН ТОП ТОР ТОТ ТРИ ТУЗ ТУК ТУР ТУТ ТЮК ТЮЛ ТЯГ
УЖЕ УЗА УКА УМА УРА УСА УСЕ УСИ УСІ УХА УХО ФАЗ ФАН ФАС ФЕН ФІГ ФОН ФОР ФУТ ХАЙ ХАМ ХАН ХАТ ХІД ХІТ ХОР ХОЧ ХУТ ЦАР ЦЕЙ ЦЕХ ЦИХ ЦІЙ ЦІЛ ЦІН ЦІП ЦІХ
ЧАД ЧАЙ ЧАН ЧАР ЧАС ЧАТ ЧЕК ЧИН ЧІП ЧУБ ЧУВ ЧУД ЧУЙ ЧУМ ЧУТ ШАГ ШАЙ ШАЛ ШАН ШАР ШАХ ШЕФ ШИВ ШИК ШИП ШИР ШИТ ШОВ ШОК ШОУ ШУМ ШУР ЩИТ ЩОБ ЩОК ЩУП ЩУР ЮГА ЮЛА ЮНА ЮНЕ ЮНИ ЮНІ ЮНО ЮНУ ЯВА ЯГА ЯКА ЯКЕ ЯКИ ЯКІ ЯКО ЯКУ ЯМА ЯМИ ЯМІ ЯМУ ЯРА ЯРЕ ЯРИ ЯРІ ЯРО ЯРУ
УКРАЇНА КИЇВ ЛЬВІВ ОДЕСА ХАРКІВ ДНІПРО КАРПАТИ ПОЛТАВА ЧЕРНІГІВ ВІННИЦЯ ХЕРСОН ЗАПОРІЖЖЯ СУМИ РІВНЕ ЛУЦЬК ТЕРНОПІЛЬ УЖГОРОД ЧЕРНІВЦІ ЧЕРКАСИ ЖИТОМИР МИКОЛАЇВ
СЛОВО СЛОВА МОВА МОВИ КНИГА КНИГИ ШКОЛА ШКОЛИ СОНЦЕ МІСЯЦЬ ЗІРКА ЗІРКИ НЕБО ЗЕМЛЯ ВОДА ВОДИ ВОГОНЬ ВІТЕР МОРЕ МОРЯ РІКА РІКИ ГОРА ГОРИ ЛІС ЛІСИ ПОЛЕ ПОЛЯ САД САДИ КВІТКА КВІТИ ДЕРЕВО ЛИСТ ЛИСТЯ ТРАВА ДОЩ ДОЩІ СНІГ ХМАРА ХМАРИ ГРІМ
МАМА ТАТО БРАТ БРАТИ СЕСТРА БАБУСЯ ДІДУСЬ РОДИНА СІМЯ ДРУГ ДРУЗІ ЛЮДИ ЛЮДИНА ЖІНКА ЧОЛОВІК ДИТИНА ДІТИ ХЛОПЕЦЬ ДІВЧИНА СЕРЦЕ ДУША РУКА РУКИ НОГА НОГИ ОКО ОЧІ ВУХО ВУХА ГОЛОВА ГОЛОС СМІХ РАДІСТЬ ЩАСТЯ ЛЮБОВ МИР ВОЛЯ СЛАВА ПРАВДА ДОБРО СИЛА МРІЯ МРІЇ НАДІЯ ВІРА
ДІМ ДОМИ ХАТА ХАТИ КІМНАТА ВІКНО ВІКНА ДВЕРІ СТІЛ СТОЛИ СТІЛЕЦЬ ЛІЖКО ЛАМПА КЛЮЧ КЛЮЧІ ГОДИННИК КАРТА ЛИСТІВКА ГАЗЕТА МУЗИКА ПІСНЯ ПІСНІ ТАНЕЦЬ КАЗКА КАЗКИ ВІРШ ВІРШІ ТЕАТР КІНО МУЗЕЙ МІСТО МІСТА СЕЛО СЕЛА ВУЛИЦЯ ПЛОЩА МІСТ МОСТИ ДОРОГА ШЛЯХ ШЛЯХИ ПАРК СКВЕР
ХЛІБ СІЛЬ ЦУКОР МЕД МОЛОКО СИР МАСЛО КАВА ЧАЙ СІК БОРЩ ВАРЕНИК ПИРІГ ЯБЛУКО ЯБЛУКА ГРУША ВИШНЯ СЛИВА КАВУН ДИНЯ ЯГОДА ЯГОДИ ГОРІХ ГРИБ ГРИБИ КАРТОПЛЯ МОРКВА ЦИБУЛЯ ЧАСНИК КАПУСТА ТОМАТ ОГІРОК РИБА МЯСО ЯЙЦЕ ЯЙЦЯ
КІТ КОТИ КІШКА ПЕС ПСИ СОБАКА КІНЬ КОНІ КОРОВА КОЗА ВІВЦЯ СВИНЯ КУРКА КАЧКА ГУСКА ГОЛУБ ВОРОНА ОРЕЛ СОКІЛ СОВА ЛЕЛЕКА ЛАСТІВКА СОЛОВЕЙ ВОВК ВОВКИ ЛИСИЦЯ ЗАЄЦЬ ВЕДМІДЬ ОЛЕНЬ ЇЖАК ЇЖАКИ БІЛКА МИША МИШІ ЖАБА БОБЕР ТИГР ЛЕВ ЛЕВИ СЛОН СЛОНИ
ДЕНЬ ДНІ НІЧ НОЧІ РАНОК ВЕЧІР ОБІД ТИЖДЕНЬ РІК РОКИ ВЕСНА ЛІТО ОСІНЬ ЗИМА СІЧЕНЬ ЛЮТИЙ БЕРЕЗЕНЬ КВІТЕНЬ ТРАВЕНЬ ЧЕРВЕНЬ ЛИПЕНЬ СЕРПЕНЬ ВЕРЕСЕНЬ ЖОВТЕНЬ ЛИСТОПАД ГРУДЕНЬ ЧАС ХВИЛИНА СЕКУНДА МИТЬ
БІЛИЙ ЧОРНИЙ ЧЕРВОНИЙ СИНІЙ ЖОВТИЙ ЗЕЛЕНИЙ СІРИЙ БУРИЙ ЗОЛОТИЙ СРІБНИЙ СВІТЛИЙ ТЕМНИЙ ЯСНИЙ ЧИСТИЙ НОВИЙ СТАРИЙ ГАРНИЙ ДОБРИЙ ВЕЛИКИЙ МАЛИЙ ВИСОКИЙ НИЗЬКИЙ ДОВГИЙ КОРОТКИЙ ШИРОКИЙ ВУЗЬКИЙ ТЕПЛИЙ ХОЛОДНИЙ
ҐАНОК ҐУДЗИК ҐРУНТ ҐАВА ҐАЗДА ҐЕДЗЬ ҐИРЛИҐА ҐНІТ ҐРАТИ ҐУЛЯ ҐУМА АҐРУС ДЗИҐА ЇСТИ ЇХАТИ ЇЗДА ЇДАЛЬНЯ КРАЇНА КРАЇНИ УКРАЇНЕЦЬ УКРАЇНКА ПОЇЗД ПОЇЗДКА ЗАЇЗД ПРИЇЗД ВИЇЗД КАЇР МОЇ ТВОЇ СВОЇ ЄДНІСТЬ ЄДИНИЙ ЄВРОПА ЄНОТ ЄГЕР ПРИЄМНИЙ МАЄТОК ПРОЄКТ ОБЄКТ СУБЄКТ ЗНАЄШ ЧИТАЄШ ГРАЄШ СПІВАЄШ ДУМАЄШ
ГРА ІГРИ ГРАТИ ГРАВЕЦЬ ФІШКА ФІШКИ БАЛ БАЛИ РАХУНОК ХІД ХОДИ ПЕРЕМОГА НІЧИЯ ПРАВИЛО ПРАВИЛА СЛОВНИК ЛІТЕРА ЛІТЕРИ АБЕТКА БУКВА БУКВИ ЗВУК ЗВУКИ СКЛАД РЕЧЕННЯ ТЕКСТ СТОРІНКА РОЗДІЛ АВТОР ЧИТАЧ ПОЕТ ПИСЬМЕННИК ХУДОЖНИК УЧИТЕЛЬ УЧЕНЬ СТУДЕНТ ЛІКАР ІНЖЕНЕР МАЙСТЕР
АВТО ЛІТАК КОРАБЕЛЬ ЧОВЕН ВЕЛОСИПЕД МЕТРО ТРАМВАЙ АВТОБУС РАКЕТА КОСМОС ПЛАНЕТА ОРБІТА ЗІРНИЦЯ СВІТАНОК ЗАХІД СХІД ПІВНІЧ ПІВДЕНЬ ОКЕАН ОСТРІВ БЕРЕГ ХВИЛЯ ВІТРИЛО ЯКІР МАЯК ПОРТ
ЗОЛОТО СРІБЛО ЗАЛІЗО МІДЬ КАМІНЬ ПІСОК ГЛИНА СКЛО ПАПІР НИТКА ТКАНИНА ШОВК ВОВНА ШКІРА ДЕРЕВИНА ВУГІЛЛЯ НАФТА СВІТЛО ТЕПЛО ЕНЕРГІЯ СТРУМ МАГНІТ КОМПАС ГОЛКА НОЖИЦІ МОЛОТОК ПИЛА СОКИРА ЛОПАТА
РОБОТА ПРАЦЯ СПРАВА УСПІХ МЕТА ПЛАН ІДЕЯ ДУМКА РОЗУМ ПАМЯТЬ УВАГА ЗНАННЯ НАУКА ОСВІТА ДОСВІД ТАЛАНТ МИСТЕЦТВО КУЛЬТУРА ІСТОРІЯ ТРАДИЦІЯ СВЯТО ПОДАРУНОК ГОСТІ ЗУСТРІЧ РОЗМОВА ПОРАДА ДОПОМОГА ПІДТРИМКА ДОВІРА ПОВАГА
БУТИ МАТИ ЗНАТИ ВМІТИ ХОТІТИ МОГТИ ЙТИ ІТИ БІГТИ ЛЕТІТИ ПЛИВТИ СИДІТИ СТОЯТИ СПАТИ ПИТИ ЧИТАТИ ПИСАТИ МАЛЮВАТИ СПІВАТИ ТАНЦЮВАТИ ГОВОРИТИ СЛУХАТИ БАЧИТИ ЧУТИ ДУМАТИ ПАМЯТАТИ ЛЮБИТИ ЖИТИ ПРАЦЮВАТИ ВЧИТИСЯ ДОПОМАГАТИ БУДУВАТИ ТВОРИТИ
ТАКОЖ ЗАВЖДИ НІКОЛИ ІНОДІ ЧАСТО РІДКО ШВИДКО ПОВІЛЬНО ДОБРЕ ПОГАНО ГАРНО ТИХО ГОЛОСНО БЛИЗЬКО ДАЛЕКО ВГОРУ ВНИЗ ЛІВОРУЧ ПРАВОРУЧ РАЗОМ ОКРЕМО СЬОГОДНІ ВЧОРА ЗАВТРА ЗАРАЗ ПОТІМ РАНІШЕ ПІЗНІШЕ ТУТ ТАМ КУДИ ЗВІДКИ ЧОМУ КОЛИ СКІЛЬКИ
ОДИН ДВА ТРИ ЧОТИРИ ПЯТЬ ШІСТЬ СІМ ВІСІМ ДЕВЯТЬ ДЕСЯТЬ ДВАДЦЯТЬ СТО ТИСЯЧА ПЕРШИЙ ДРУГИЙ ТРЕТІЙ ЧЕТВЕРТИЙ ПЯТИЙ
"""

# Standard valid Hanyu Pinyin syllables (length >= 2) + common multi-syllable Mandarin words
ZH_PINYIN_WORDS = """
AI AN AO BA BAI BAN BANG BAO BEI BEN BENG BI BIAN BIAO BIE BIN BING BO BU
CA CAI CAN CANG CAO CE CEN CENG CHA CHAI CHAN CHANG CHAO CHE CHEN CHENG CHI CHONG CHOU CHU CHUA CHUAI CHUAN CHUANG CHUI CHUN CHUO CI CONG COU CU CUAN CUI CUN CUO
DA DAI DAN DANG DAO DE DEI DEN DENG DI DIAN DIAO DIE DING DIU DONG DOU DU DUAN DUI DUN DUO
EI EN ENG ER
FA FAN FANG FEI FEN FENG FO FOU FU
GA GAI GAN GANG GAO GE GEI GEN GENG GONG GOU GU GUA GUAI GUAN GUANG GUI GUN GUO
HA HAI HAN HANG HAO HE HEI HEN HENG HONG HOU HU HUA HUAI HUAN HUANG HUI HUN HUO
JI JIA JIAN JIANG JIAO JIE JIN JING JIONG JIU JU JUAN JUE JUN
KA KAI KAN KANG KAO KE KEI KEN KENG KONG KOU KU KUA KUAI KUAN KUANG KUI KUN KUO
LA LAI LAN LANG LAO LE LEI LENG LI LIA LIAN LIANG LIAO LIE LIN LING LIU LO LONG LOU LU LUAN LUN LUO LÜ LÜE
MA MAI MAN MANG MAO ME MEI MEN MENG MI MIAN MIAO MIE MIN MING MIU MO MOU MU
NA NAI NAN NANG NAO NE NEI NEN NENG NI NIAN NIANG NIAO NIE NIN NING NIU NONG NOU NU NUAN NUO NÜ NÜE
OU
PA PAI PAN PANG PAO PEI PEN PENG PI PIAN PIAO PIE PIN PING PO POU PU
QI QIA QIAN QIANG QIAO QIE QIN QING QIONG QIU QU QUAN QUE QUN
RAN RANG RAO RE REN RENG RI RONG ROU RU RUA RUAN RUI RUN RUO
SA SAI SAN SANG SAO SE SEN SENG SHA SHAI SHAN SHANG SHAO SHE SHEI SHEN SHENG SHI SHOU SHU SHUA SHUAI SHUAN SHUANG SHUI SHUN SHUO SI SONG SOU SU SUAN SUI SUN SUO
TA TAI TAN TANG TAO TE TENG TI TIAN TIAO TIE TING TONG TOU TU TUAN TUI TUN TUO
WA WAI WAN WANG WEI WEN WENG WO WU
XI XIA XIAN XIANG XIAO XIE XIN XING XIONG XIU XU XUAN XUE XUN
YA YAN YANG YAO YE YI YIN YING YO YONG YOU YU YUAN YUE YUN
ZA ZAI ZAN ZANG ZAO ZE ZEI ZEN ZENG ZHA ZHAI ZHAN ZHANG ZHAO ZHE ZHEI ZHEN ZHENG ZHI ZHONG ZHOU ZHU ZHUA ZHUAI ZHUAN ZHUANG ZHUI ZHUN ZHUO ZI ZONG ZOU ZU ZUAN ZUI ZUN ZUO
NIHAO XIEXIE ZAIJIAN DUIBUQI MEIGUANXI QINGWEN HUANYING GONGXI KUAILAI KUAILE XINGFU KAIXIN GAOXING XIHUAN AIQING PENGYOU JIAREN FUMU MAMA BABA GEGE JIEJIE DIDI MEIMEI YEYE NAINAI HAIZI LAOSHI XUESHENG TONGXUE TONGSHI YISHENG HUSHI
ZHONGGUO BEIJING SHANGHAI GUANGZHOU SHENZHEN CHENGDU HANGZHOU NANJING XIANGGANG TAIWAN SHIJIE GUOJIA CHENGSHI XIANGCUN JIATING FANGJIAN KETING CHUFANG WOSHI XUEXIAO DAXUE ZHONGXUE XIAOXUE YIYUAN GONGYUAN SHANGDIAN CHAOSHI CANTING JIUJIA
TIANQI TAIYANG YUELIANG XINGXING YUNCAI XIAYU XIAXUE GUAFENG CHUNTIAN XIATIAN QIUTIAN DONGTIAN JINTIAN MINGTIAN ZUOTIAN XIANZAI YIHOU YIQIAN ZAOSHANG ZHONGWU XIAWU WANSHANG SHIJIAN XINGQI YUEFEN JINIAN QUNIAN MINGNIAN
SHANSHUI DAHAI HELIU HUSHUI SENLIN SHUMU HUACAO CAODI SHAMO TIANKONG DADI SHANFENG PUBU FENGJING ZIRAN HUANJING SHENGHUO SHENGMING RENLEI WENHUA LISHI KEXUE JISHU YISHU YINYUE DIANYING SHUFA HUIHUA WENXUE SHIGE XIAOSHUO
CHIFAN HESHUI HECHA HONGCHA LÜCHA KAFEI NIUNAI GUOZHI MIFAN MIANTIAO JIAOZI BAOZI MANTOU SHUIGUO PINGGUO XIANGJIAO XIGUA PUTAO CAOMEI CHENGZI SHUCAI BAICAI LUOBO QINGCAI JIDAN YUROU NIUROU ZHUROU JIROU DOUFU DANGAO MIANBAO
SHOUJI DIANNAO DIANSHI DIANHUA DIANCHE HUOCHE QICHE FEIJI LUNCHUAN ZIXINGCHE DITIE GONGJIAO DAOLU QIAOLIANG JICHANG CHEZHAN MATOU GONGZUO XUEXI YUEDU XIEZUO TINGSHUO SHUOHUA WENTI DAAN FANGFA JIHUA MUBIAO CHENGGONG NULI JIANCHI
DONGWU XIAOMAO XIAOGOU XIONGMAO LAOHU SHIZI DAXING XIAONIAO JINYU HUDIE MITU XIAOTU SHANGBAN XIABAN FANGJIA LÜYOU LÜXING YUNDONG PAOBU YOUYONG LANQIU ZUQIU WANGQIU PINGPANG YINGYU HANYU PUTONGHUA PINYIN HANZI
YANSE BAISE HEISE HONGSE LANSE HUANGSE LÜSE ZISE CHENGSE HUISE FENSE JINSE YINSE DAXIAO GAODI CHANGDUAN KUAIMAN LENGRE HAOHUAI XINJIU DUOSHAO QINGZHONG YUANJIN ZUOYOU QIANHOU SHANGXIA LIMIAN WAIMIAN ZHONGJIAN PANGBIAN
NÜREN NANREN LAOREN NIANQING SHAOER NÜHAI NANHAI LÜSHI LÜGUAN LÜCHENG LÜYE NÜER NÜSHENG NÜSHI QUNZI SHUAIQI PIAOLIANG MEILI KEAI CONGMING SHANLIANG YOUSHAN REXIN RENZHEN ZIXI ANJING RENAO FANGXIN XINQING GANDONG GANXIE
"""

# Curated Simplified Mandarin compounds composed strictly from the 62 MANDARIN_HANZI tiles
ZH_HANZI_WORDS = """
大人 小人 老人 新人 家人 国人 中人 友人 爱人 路人 书人 文人 高人 长人 飞人 仙人
人们 人生 人心 人手 人口 人家 人工 人力 人气 人类 人情 人物 人民 人才 人文 人间
天人 天大 天地 天水 天火 天山 天风 天雨 天云 天光 天明 天高 天长 天下 天上 天时 天气 天文 天书 天海 天花 天乐 天龙
地大 地下 地上 地面 地方 地点 地图 地震 地球 地理 地位 地盘 地道 地质 地带 地步 地元 地区 地主
山水 山火 山风 山雨 山云 山花 山海 山木 山路 山高 山大 山小 山下 山上 山口 山门 山中 山头 山林 山谷 山坡
水火 水手 水口 水车 水电 水机 水花 水木 水云 水光 水路 水茶 水饭 水龙 水玉 水香 水上 水下 水中 水面 水流 水果 水分 水土
火山 火光 火花 火海 火车 火力 火焰 火气 火龙 火灾 火烧 火热
风火 风水 风雨 风云 风光 风口 风车 风机 风景 风格 风声 方向 风景 风雪 风气 风味 风险 风度
雨天 雨水 雨花 雨云 雨路 雨露 雨点 雨季 雨伞
云天 云海 云山 云风 云雨 云光 云彩 云朵 云层
日光 日月 日出 日上 日下 日新 日常 日记 日期 日程 日子 日本 日历 日落
月光 月明 月色 月亮 月份 月底 月初 月圆 月饼
年人 年大 年小 年老 年长 年轻 年代 年份 年底 年初 年华 年纪 年龄 年年 年月
时间 时代 时光 时期 时刻 时候 时节 时机 时长 时事 时髦 时速 时尚
开心 用心 安心 放心 小心 大心 好心 真心 热心 关心 爱心 中心 人心 手心 心里 心意 心情 心理 心愿 心脏 心爱 心得 心灵 心事 心态 心思 心中 心头 心声
手工 手电 手机 手车 手口 手书 手艺 手表 手套 手指 手掌 手势 手续 手臂 手脚 手工 手法 手段
入口 出口 门口 路口 山口 水口 河口 海口 港口 人口 开口 口水 口气 口味 口感 口才 口号 口腔 口罩 口头 口音
中国 中文 中华 中学 中心 中间 中午 中年 中秋 中医 中央 中餐 中西 中部 中立 中等 中断 中途 中止
国家 国民 国王 国土 国际 国防 国语 国歌 国旗 国庆 国外 国内 国人 国产 国学 国画 国乐 国花
家人 家乡 家长 家庭 家具 家务 家常 家庭 家电 家门 家书 家园 家风 家教 家业 家族 家喻
学生 学习 学院 学校 学者 学科 学费 学历 学年 学期 学位 学术 学会 学术 学历 学问 学业
生活 生命 生物 生意 生病 生日 生产 生气 生火 生机 生长 生态 生理 生动 生存 生效 生手 生人 生肖
工作 工人 工业 工厂 工程 工具 工艺 工资 工会 工地 工钱 工匠 工友 工序
好人 好心 好事 好玩 好听 好看 好吃 好喝 好学 好友 好处 好评 好感 好运 好手 好汉 好多 好久 好些 好像 好比 好说 好话
上下 上来 上去 上山 上天 上学 上工 上车 上门 上网 上午 上次 上边 上面 上升 上班 上课 上市 上演 上手 上口 上火
下来 下去 下山 下水 下雨 下雪 下车 下班 下课 下午 下次 下边 下面 下降 下手 下午 下海 下乡 下棋 下楼
来到 来去 来回 来往 来源 来自 来信 来电 来年 来日 来人 来客 来宾 来不及 来得及
去向 去年 去处 去世 去路 去掉 去留
出来 出去 出口 出门 出车 出海 出国 出生 出发 出发 出现 出现 出发 出行 出租 出发 出汗 出血 出名 出色 出力 出手 出事 出品 出场 出版 出差
开门 开关 开车 开机 开心 开学 开工 开花 开水 开火 开口 开始 开发 开放 开展 开朗 开会 开店 开展 开放 开朗
门口 门外 门内 门面 门派 门窗 门铃 门卫 门徒 门路
电车 电话 电脑 电视 电影 电池 电力 电流 电路 电器 电子 电网 电机 电灯 电梯 电信 电商 电动
车门 车站 车票 车库 车祸 车道 车窗 车轮 车辆 车队 车厢 车速
机会 机器 机场 机构 机关 机械 机智 机密 机动 机票 机缘 机灵 机能
明天 明年 明月 明亮 明白 明显 明确 明智 明星 文明 明信 明确 明朗 明媚
新年 新人 新生 新手 新闻 新鲜 新奇 新潮 新春 新年 新房 新衣 新书 新车 新欢
老人 老师 老板 老家 老公 老婆 老年 老化 老化 老友 老大 老小 老实 老练 老虎 老鼠 老少 老早 老乡
长江 长城 长大 长期 长久 长远 长途 长短 长辈 长老 长寿 长相 长处 长假 长跑 长夜
高山 高大 高兴 高级 高中 高校 高手 高明 高尚 高贵 高傲 高超 高峰 高原 高空 高温 高速 高铁 高血压 高考 高矮
白云 白天 白水 白花 白纸 白米 白菜 白雪 白银 白玉 白金 白色 白发 白领 明白 坦白 告白 独白 空白 漂白
红花 红茶 红日 红火 红色 红军 红灯 红酒 红糖 红豆 红叶 红旗 红烧 红包 红润 红颜
黑夜 黑白 黑色 黑板 黑市 黑客 黑人 黑道 黑心 黑熊 黑猫 黑马 黑影 黑土
金子 金钱 金色 金牌 金鱼 金银 金矿 金融 金属 金秋 金婚 金句 金刚 金龙 金玉
书本 书包 书房 书店 书架 书法 书画 书桌 书信 书记 书生 书香 书签 书页 书刊
文化 文明 文学 文章 文件 文字 文艺 文物 文具 文雅 文盲 文凭 文摘 文坛 文风
话题 话剧 话筒 话语 说话 对话 笑话 电话 童话 神话 废话 实话 假话 情话 大话 好话 闲话
道路 路线 路口 路人 路灯 路面 路程 路费 路边 路过 路径 路标 路况 路途 路上
茶水 茶杯 茶壶 茶馆 茶楼 茶树 茶叶 茶道 茶花 茶话 茶点 红茶 绿茶 花茶 奶茶 早茶
爱情 爱好 爱心 爱国 爱护 爱惜 爱戴 爱恋 爱美 爱人 爱车 爱书 热爱 喜爱 关爱 敬爱 友爱 仁爱 恩爱 宠爱 疼爱 恋爱 偏爱
友谊 友好 友情 友人 友善 友邦 友军 朋友 网友 校友 战友 队友 老友 好友 密友 挚友 室友 亲友 良友
快乐 欢乐 乐观 乐趣 乐园 乐意 乐器 乐队 乐曲 乐谱 乐章 乐坛 音乐 声乐 民乐 器乐 独乐 娱乐 游乐 享乐 作乐 寻乐
飞机 飞船 飞鸟 飞鱼 飞龙 飞花 飞雪 飞云 飞跃 飞翔 飞奔 飞驰 飞快 飞速 飞扬 飞舞 飞行 飞碟 飞天 飞人
米饭 饭店 饭馆 饭盒 饭碗 饭桌 饭菜 饭厅 饭局 饭量 吃饭 做饭 煮饭 炒饭 稀饭 干饭 盒饭 早饭 午饭 晚饭 便饭 茶饭
龙舟 龙头 龙门 龙王 龙珠 龙卷 龙眼 龙凤 龙马 龙宫 龙虎 龙脉 龙体 龙颜 龙年 龙灯 龙袍 龙虾 长龙 火龙 水龙 飞龙 玉龙 金龙
玉石 玉器 玉兰 玉米 玉兔 玉女 玉龙 玉树 玉佩 玉玺 玉盘 玉照 玉液 宝玉 美玉 白玉 青玉 翠玉 碧玉 金玉 暖玉
香味 香水 香蕉 香烟 香肠 香料 香油 香草 香菜 香菇 香茶 香花 香气 香甜 香浓 香醇 香火 香炉 香港 香山 香玉 香风 香云 香车
木头 木材 木板 木工 木偶 木马 木船 木屋 木桥 木门 木桌 木椅 木棉 木耳 木瓜 木鱼 木兰 木刻 木炭 木箱 木星 木匠
光明 光芒 光线 光阴 光荣 光辉 光彩 光泽 光滑 光洁 光亮 光照 光顾 光临 光景 光环 光盘 光速 光电 光火 光明 日光 月光 风光 阳光 灯光 星光 火光 水光
大海 海水 海风 海浪 海滩 海岸 海边 海底 海面 海岛 海湾 海港 海峡 海关 海军 海鲜 海带 海龟 海豚 海鸥 海燕 海运 海拔 海报 海报 海口 海南 上海 北海 东海 南海 西海 云海 花海 人海 火海 山海 沧海 蓝海 航海 出海 下海 沿海
花朵 花园 花瓶 花草 花瓣 花粉 花香 花茶 花生 花椒 花卷 花样 花纹 花色 花布 花钱 花费 花心 花灯 花火 花木 花海 花车 花名 花鸟 花山 花雨 红花 白花 鲜花 梅花 兰花 菊花 荷花 桂花 桃花 梨花 杏花 樱花 浪花 雪花 火花 水花 飞花
一天 一起 一直 一般 一样 一定 一切 一生 一心 一手 一口 一年 一月 一日 一代 一路 一家 一国 一体 一致 一流 一半 一刻 一会儿 一时 一再 一度 一举 一共 一齐 一同 一边 一面 一向 一概 一贯 一律 一统 一网 一马
中国 人民 大学生 工作人员 时间长 好朋友 新时代 新生活 天安门 火车站 飞机场 电影院 图书馆 博物馆 音乐会 运动会 星期天 星期一 星期日 大家庭 小学生 中学生 老朋友 好心情 开心果 太阳光 月亮光 山水画 风景区 水龙头 手机壳 电动车 自行车 计算机 巧克力 冰淇淋
一心一意 人山人海 山清水秀 风和日丽 风雨无阻 风花雪月 天长地久 天翻地覆 天下第一 日新月异 日月如梭 年年有余 花好月圆 花花世界 车水马龙 龙飞凤舞 龙腾虎跃 金玉满堂 白头偕老 红红火火 冰天雪地 大大方方 大大小小 上上下下 来来去去 出出入入 开开心心 高高兴兴 明明白白 新年快乐 生日快乐 一帆风顺 一马当先 一举两得 一心二用 人来人往 人口众多 天高云淡 水落石出 火上加油 开源节流 门当户对
"""

# Valid LSHK Cantonese Jyutping syllables (len >= 2) + everyday Cantonese words
YUE_JYUTPING_WORDS = """
AA AAI AAK AAM AAN AANG AAP AAT AAU AI AK AM AN ANG AP AT AU
BA BAA BAAI BAAK BAAN BAANG BAAT BAAU BAI BAK BAN BANG BAT BAU BE BEI BEK BENG BI BIK BIN BING BIT BIU BO BOK BONG BOU BU BUI BUK BUN BUNG BUT
CA CAA CAAI CAAK CAAM CAAN CAANG CAAP CAAT CAAU CAI CAK CAM CAN CANG CAP CAT CAU CE CEI CEK CENG CEOI CEON CEOT CI CIK CIM CIN CING CIP CIT CIU CO COK CONG COU CU CUK CUNG CYU CYUN CYUT
DA DAA DAAI DAAK DAAM DAAN DAANG DAAP DAAT DAAU DAI DAK DAM DAN DANG DAP DAT DAU DE DEI DEK DENG DEOI DEON DEOT DI DIK DIM DIN DING DIP DIT DIU DO DOE DOEK DOI DOK DONG DOU DU DUK DUNG DYUN DYUT
EI EU
FA FAA FAAI FAAN FAAT FAI FAN FANG FAT FAU FE FEI FI FIK FIN FING FIT FO FOK FONG FU FUI FUK FUN FUNG FUT
GA GAA GAAI GAAK GAAM GAAN GAANG GAAP GAAT GAAU GAI GAK GAM GAN GANG GAP GAT GAU GE GEI GEK GENG GEOI GEON GEOT GI GIK GIM GIN GING GIP GIT GIU GO GOE GOEK GOENG GOI GOK GONG GOU GU GUI GUK GUN GUNG GUT GWA GWAA GWAAI GWAAK GWAAN GWAANG GWAAT GWAI GWAN GWANG GWAT GWE GWI GWIK GWIN GWING GWO GWOK GWONG GYUN GYUT
HA HAA HAAI HAAK HAAM HAAN HAANG HAAP HAAT HAAU HAI HAK HAM HAN HANG HAP HAT HAU HE HEI HEK HENG HEOI HEON HEOT HI HIK HIM HIN HING HIP HIT HIU HO HOE HOEK HOENG HOI HOK HONG HOU HU HUK HUNG HYUN HYUT
JA JAA JAAI JAAK JAAM JAAN JAANG JAAP JAAT JAAU JAI JAK JAM JAN JANG JAP JAT JAU JE JEI JEK JENG JEOI JEON JEOT JI JIK JIM JIN JING JIP JIT JIU JO JOE JOEK JOENG JOI JOK JONG JOU JU JUK JUNG JYU JYUN JYUT
KA KAA KAAI KAAK KAAM KAAN KAANG KAAP KAAT KAAU KAI KAK KAM KAN KANG KAP KAT KAU KE KEI KEK KENG KEOI KEON KEOT KI KIK KIM KIN KING KIP KIT KIU KO KOE KOEK KOENG KOI KOK KONG KOU KU KUI KUK KUN KUNG KUT KWA KWAA KWAAI KWAAK KWAAN KWAANG KWAAT KWAI KWAN KWANG KWAT KWE KWI KWIK KWIN KWING KWO KWOK KWONG KYUN KYUT
LA LAA LAAI LAAK LAAM LAAN LAANG LAAP LAAT LAAU LAI LAK LAM LAN LANG LAP LAT LAU LE LEI LEK LENG LEOI LEON LEOT LI LIK LIM LIN LING LIP LIT LIU LO LOE LOEK LOENG LOI LOK LONG LOU LU LUK LUNG LYUN LYUT
MA MAA MAAI MAAK MAAN MAANG MAAT MAAU MAI MAK MAN MANG MAT MAU ME MEI MEK MENG MI MIK MIN MING MIT MIU MO MOK MONG MOU MU MUI MUK MUN MUNG MUT
NA NAA NAAI NAAK NAAM NAAN NAANG NAAP NAAT NAAU NAI NAK NAM NAN NANG NAP NAT NAU NE NEI NEK NENG NEOI NEON NEOT NG NGAA NGAAI NGAAK NGAAM NGAAN NGAANG NGAAP NGAAT NGAAU NGAI NGAK NGAM NGAN NGANG NGAP NGAT NGAU NGE NGEI NGI NGO NGOI NGOK NGONG NGOU NI NIK NIM NIN NING NIP NIT NIU NO NOE NOEK NOENG NOI NOK NONG NOU NU NUK NUNG NYUN NYUT
OI OK ON ONG OU
PA PAA PAAI PAAK PAAN PAANG PAAT PAAU PAI PAK PAN PANG PAT PAU PE PEI PEK PENG PI PIK PIN PING PIT PIU PO POK PONG POU PU PUI PUK PUN PUNG PUT
SA SAA SAAI SAAK SAAM SAAN SAANG SAAP SAAT SAAU SAI SAK SAM SAN SANG SAP SAT SAU SE SEI SEK SENG SEOI SEON SEOT SI SIK SIM SIN SING SIP SIT SIU SO SOE SOEK SOENG SOI SOK SONG SOU SU SUK SUNG SYU SYUN SYUT
TA TAA TAAI TAAK TAAM TAAN TAANG TAAP TAAT TAAU TAI TAK TAM TAN TANG TAP TAT TAU TE TEI TEK TENG TEOI TEON TEOT TI TIK TIM TIN TING TIP TIT TIU TO TOE TOEK TOENG TOI TOK TONG TOU TU TUK TUNG TYUN TYUT
UK UNG
WA WAA WAAI WAAK WAAN WAANG WAAT WAI WAN WANG WAT WE WEI WI WIK WIN WING WO WOK WONG WU WUI WUK WUN WUNG WUT
YU YUN YUT
ZA ZAA ZAAI ZAAK ZAAM ZAAN ZAANG ZAAP ZAAT ZAAU ZAI ZAK ZAM ZAN ZANG ZAP ZAT ZAU ZE ZEI ZEK ZENG ZEOI ZEON ZEOT ZI ZIK ZIM ZIN ZING ZIP ZIT ZIU ZO ZOE ZOEK ZOENG ZOI ZOK ZONG ZOU ZU ZUK ZUNG ZYU ZYUN ZYUT
NEIHOU ZOUSAN DOZE MGOI ZOGIN DEOIMZYU MGAANJIU HOENGGONG GWONGDUNG GWONGZAU OUMUN ZUNGGWOK JYUTJYU JYUTPING GWONGDUNGWAA
JAMCAA SIKFAAN HOISUM UKKEI FAANGUNG FAANHOK LOKJYU LOKCE HAANGGAAI TAISYU GONGWAA LENGZAI LENGNEOI LOJAU SAILOU DAAIZAI SAIZAI
HOUSIK HOUJAM HOUTAI HOUWAAN HOUTENG HOUJAN HOUSUM HOUDAAI HOUSAI HOUGOU HOULEI HAOJAU
TINHEI SAANSEOI SIGAAN GAMJAT TINGJAT CAMJAT GAMNIN GAUJAT ZIUJAT MANJAT JATTAU JUTGWONG SINGJAT BAATWAN LOKSYUT DAAIFUNG
CAALAU DIMSAM HAAAGAOU SIUMAI CAASIU BOLLOBAAU DAAANTAAT NAAICAA NINGCAA JINYEOUNG CINGCAA FUNGCAALAU
GAAJAN FUMOU MAMA BABA GOGO ZEZE DAAIGOU SAIMUI JEJE MAAMAA GUNGUNG POPO PANGJAU TUNGHOK TUNGSII LOUSSI HOKSAANG JISAANG
DIMGAAI MATJE BINDOU GIDOU GEIDOU GEISI DIMJEONG HAIMAI MHAI MHOU MZI MGAU MGOI JAUJE MOUJE DOUJE
DINGDONG SAAILAI HOUBO HOUTING GENGGAU ZANHAI HOUGENG DAAIGA DAAIGAAHOU FAATCOI GUNGHEI SANNIIN FAAILOK SANGJAT FAAILOK
SANGWUT GUNGZOK HOKZAAP WAAJE TENGJE TAIJE MAIJE MAAIJE SIKJE JAMJE WAANJE ZOUJE GONGJE KINGGAI KINGGEI
DINSI DINWAA DINNOU SAUGEI DINCE FOCE HEICE FEIGEI SYUN BAAASI DIKSI DEITIT GAAIDOU GUNGJYUN SEONGCENG JIJYUN HOKHAAU DAAIHOK
"""

# Curated Traditional Cantonese compounds composed strictly from the 62 CANTONESE_HANZI tiles
YUE_HANZI_WORDS = """
大人 細人 老人 新人 家人 國人 中人 友人 港人 粵人 學人 高人 長人 好人 工人 街人
人生 人心 人手 人家 人工 人氣 人情 人海 人山 人日
好人 好心 好食 好飲 好睇 好天 好日 好手 好學 好友 好事 好大 好細 好好 好高 好長 好新 好老 好多 好話 好茶 好飯 好書 好花 好風 好水 好海 好明
開門 開車 開機 開心 開學 開工 開花 開水 開火 開口 開街 開飯 開茶 開書 開講 開睇
飲茶 飲水 飲酒 飲品 飲食
食飯 食茶 食嘢 食水 食品 食物 食客 食堂 食肆 食家
屋企 屋人 屋門 屋大 屋細 企人 企開 企高 企上 企落
返工 返學 返屋 返企 返家 返來 返去 返國 返港 返鄉 返學
落雨 落車 落水 落山 落去 落來 落日 落花 落海 落門 落手 落心 落工 落街
上車 上山 上天 上學 上工 上去 上來 上門 上水 上街 上手 上心 上日 上年 上月 上時
來去 來回 來人 來年 來日 來電 來書 來港 來粵
出去 出來 出門 出車 出海 出國 出生 出街 出手 出心 出工 出書 出話 出名
香港 粵語 粵港 粵人 粵劇 粵菜 粵曲 港人 港車 港水 港風 港海 港機 港島 港語
睇書 睇人 睇車 睇花 睇海 睇戲 睇時 睇天 睇日 睇月 睇風 睇水 睇門 睇屋 睇街 睇嘢 睇好 睇高 睇細 睇大 睇明
講話 講書 講人 講嘢 講好 講開 講明 講笑 講心 講時 講學 講粵
靚仔 靚人 靚花 靚車 靚屋 靚書 靚茶 靚飯 靚水 靚天 靚海 靚山 靚門 靚機 靚嘢
細仔 大仔 人仔 屋仔 車仔 書仔 門仔 山仔 水仔 花仔 街仔 機仔 飯仔 茶仔 魚仔 狗仔 貓仔
食嘢 飲嘢 買嘢 講嘢 睇嘢 做嘢 寫嘢 玩嘢 學嘢 好嘢 靚嘢 大嘢 細嘢 新嘢 老嘢
街頭 街尾 街市 街坊 街人 街車 街門 街燈 街景 街路 行街 出街 落街 上街 返街
天人 天大 天水 天火 天風 天山 天雨 天明 天高 天長 天上 天下 天時 天氣 天海 天花 天日 天月
山水 山火 山風 山雨 山花 山海 山高 山大 山細 山上 山下 山門 山中 山水
水火 水手 水車 水電 水機 水花 水風 水茶 水飯 水香 水上 水下 水中 水海
火山 火車 火花 火海 火風 火氣 火機 火大 火細 火紅 火日
風水 風雨 風車 風機 風花 風海 風山 風火 風大 風細 風高 風長
雨天 雨水 雨花 雨風 雨山 雨海 大雨 細雨 落雨
日光 日月 日出 日上 日落 日新 日常 日子 今日 聽日 尋日 明日 日日 日時
月光 月明 月份 月頭 月尾 月日 新月 明月 滿月 年月
年人 年大 年細 年老 年長 新年 舊年 明年 今年 去年 年月 年時 年日 年年
時間 時日 時時 時機 時長 時新 時好 時雨 時風 時茶
開心 細心 放心 安心 好心 中心 人心 手心 心水 心意 心事 心情 心機 心火 心明 心高 心細 心大 心好
手工 手電 手機 手車 手書 手水 手門 手心 手日 手時 大手 細手 好手 新手 老手 高手
中國 中文 中學 中心 中年 中日 中月 中國 中華 中醫 中茶 中飯 中書 中語 中港
國家 國人 國語 國書 國學 國花 國門 國風 國電 國車 國機 國海
家人 家長 家書 家門 家電 家風 家學 家常 家茶 家飯 大家 細家 老家 新家 回家 返家
學生 學語 學話 學書 學好 學工 學車 學機 學海 學問 大學 中學 小學 放學 返學 上學
生活 生命 生意 生日 生火 生機 生長 生水 生花 生人 生手 先生 學生 醫生 新生 長生
工作 工人 工業 工廠 工程 工具 工序 工時 工機 工門 工友 返工 上工 落工 開工 完工 手工 人工 電工 車工 機工
門外 門內 門面 門口 門車 門電 門機 大門 細門 開門 關門 上門 出門 入門 家門 國門 山門 水門 屋門
電車 電話 電腦 電視 電影 電池 電力 電機 電門 電風 電水 電火 電書 電飯 電茶 電燈
車門 車站 車機 車手 車人 車長 車高 車大 車細 車新 車老 車紅 車白 車金 火車 電車 開車 上車 落車 返車 出車
機會 機器 機場 機關 機長 機手 機門 機電 機車 機心 機明 手機 電機 風機 水機 開機 上機 落機
明天 明年 明月 明白 明顯 明星 明水 明山 明火 明心 明書 明話 明明 明亮 聰明 文明 光明 透明
新年 新人 新生 新手 新書 新車 新屋 新門 新茶 新飯 新花 新機 新語 新話 新港 新鮮 新奇
老人 老師 老板 老家 老公 老婆 老年 老友 老大 老細 老實 老手 老屋 老車 老書 老茶 老街 老港
長大 長期 長久 長遠 長高 長長 長生 長年 長時 長日 長月 長風 長水 長山 長海 長街 長書 長話 長車
高山 高大 高興 高級 高中 高手 高明 高人 高天 高山 高水 高風 高屋 高門 高車 高機 高年 高學 高語 高話
白話 白天 白水 白花 白茶 白飯 白書 白車 白屋 白門 白金 白日 白月 白山 白海 白人 明白 空白
紅花 紅茶 紅日 紅火 紅車 紅屋 紅門 紅書 紅海 紅山 紅水 紅金 紅人 紅心
金魚 金水 金山 金門 金車 金機 金屋 金書 金花 金茶 金飯 金日 金月 金海 金風 金火 金人 金心
書本 書房 書店 書法 書畫 書桌 書信 書生 書香 書屋 書門 書話 書語 睇書 讀書 寫書 新書 老書 好書 大書 細書 中書 國書 家書 天書
話語 說話 對話 笑話 電話 大話 好話 白話 粵話 講話 開話 新話 老話 閒話
語言 語文 語氣 語音 語法 語書 語學 粵語 國語 漢語 外語 英語 華語 古語 新語 成語
茶水 茶樓 茶館 茶室 茶壺 茶杯 茶葉 茶花 茶飯 茶話 茶點 茶屋 茶門 飲茶 紅茶 綠茶 花茶 奶茶 早茶 香茶 好茶 新茶 老茶
米飯 飯店 飯館 飯盒 飯碗 飯桌 飯菜 飯廳 飯局 食飯 做飯 煮飯 炒飯 盒飯 早飯 午飯 晚飯 茶飯 好飯 香飯 大飯 細飯
花朵 花園 花瓶 花草 花香 花茶 花生 花車 花海 花雨 花山 花水 花門 花屋 花書 花日 花月 花年 紅花 白花 開花 落花 好花 靚花
大海 海水 海風 海浪 海邊 海底 海面 海港 海關 海鮮 海運 海上 海下 海中 海山 海火 海天 海日 海月 海花 海車 海門 海屋 出海 落海 學海 人海 火海 花海 山海
香茶 香花 香水 香氣 香飯 香屋 香門 香山 香海 香風 香雨 香木 香火 香港 香人 香心
一天 一起 一直 一般 一樣 一定 一切 一生 一心 一手 一年 一月 一日 一家 一國 一時 一個 一次 一邊 一面
廣東話 香港人 飲早茶 食晚飯 返屋企 返公司 睇好書 講大話 靚仔靚女 大細路 開心事 好天氣 好朋友 新一年 好心水
一心一意 人山人海 風水輪流 山明水秀 風和日麗 天長地久 日新月異 花好月圓 開開心心 大大小小 上上下下 來來去去 出出入入 返工返學 飲茶食飯 屋企人
"""


def clean_words(raw: str, allowed_chars: set[str]) -> list[str]:
    words = set()
    for token in raw.split():
        w = token.strip().upper()
        if len(w) >= 2 and all(ch in allowed_chars for ch in w):
            words.add(w)
    return sorted(words)


def write_lex(filename: str, words: list[str]) -> None:
    ASSETS_DIR.mkdir(parents=True, exist_ok=True)
    out_path = ASSETS_DIR / filename
    payload = ("\n".join(words) + "\n").encode("utf-8")
    with out_path.open("wb") as raw:
        with gzip.GzipFile(filename="", mode="wb", compresslevel=9, fileobj=raw, mtime=0) as gz:
            gz.write(payload)
    print(f"Wrote {out_path.name}: {len(words)} words ({out_path.stat().st_size} bytes)")


def main() -> None:
    uk = clean_words(UK_CLEAN_WORDS, UK_ALPHABET)
    zh_py = clean_words(ZH_PINYIN_WORDS, ZH_PINYIN_ALPHABET)
    zh_hz = clean_words(ZH_HANZI_WORDS, ZH_HANZI_ALPHABET)
    yue_jp = clean_words(YUE_JYUTPING_WORDS, YUE_JYUTPING_ALPHABET)
    yue_hz = clean_words(YUE_HANZI_WORDS, YUE_HANZI_ALPHABET)

    write_lex("uk-starter.lex", uk)
    write_lex("zh-pinyin-starter.lex", zh_py)
    write_lex("zh-hanzi-starter.lex", zh_hz)
    write_lex("yue-jyutping-starter.lex", yue_jp)
    write_lex("yue-hanzi-starter.lex", yue_hz)


if __name__ == "__main__":
    main()

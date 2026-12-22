# Shaxmat — Nokia uchun kuchli shaxmat boti

Java ME ilovasi (CLDC 1.1 / MIDP 2.0). Nokia C2-01 va boshqa Series 40 telefonlarda ishlashi kerak. Android'da J2ME Loader orqali ham ochiladi.

## O'rnatish

1. `Shaxmat.jar` faylini Redmi'ga yuklab ol.
2. Redmi'da faylni tanla: **Ulashish → Bluetooth → Nokia**.
3. Nokia'da kelgan xabarni och va o'rnatishni tasdiqla. Ilova **Ilovalar** yoki **O'yinlar** papkasida paydo bo'ladi.
4. Ilova internet so'ramaydi va hech qanday ruxsat talab qilmaydi.

## Boshqaruv

| Tugma | Vazifa |
|---|---|
| 2 4 6 8 / strelkalar | Kursorni yurgizish |
| 1 3 7 9 | Diagonal bo'ylab yurgizish |
| 5 / markaziy tugma | Donani tanlash va yurish |
| * | Yurishni qaytarish |
| # | Taxtani aylantirish |
| 0 | Maslahat |
| 5 (bot o'ylayotganda) | Bot hozir yursin |
| Chap yoki o'ng soft-tugma | Menyu |

O'yin har yurishdan keyin avtomatik saqlanadi.

### Raqam bilan tez kiritish

Menyu → Kiritish: raqamlar. Ustun (a=1 … h=8) va qator raqamini tering:
e2-e4 = **5 2 5 4**, g1-f3 = **7 1 6 3**. 9 — tozalash (bot o'ylayotganda — "hozir yursin").

### Blits soati

Menyu → Blits soati: 1, 3, 5, 10 yoki 15 daqiqa. Bot to'liq kuchda o'ynaydi va har yurishga qolgan vaqtga
qarab o'ylaydi. Yurishni boshqa taxtaga ko'chirish uchun har safar 4 soniya hisobga olinadi; 5 daqiqada
60 yurishlik o'yinga ham vaqt yetadi. O'ng pastda taxminiy qolgan vaqt ko'rinadi.

## Darajalar

Bot qancha ko'p o'ylasa, shuncha kuchli o'ynaydi. Reytinglar taxminiy, telefon tezligiga bog'liq.

| Daraja | O'ylash vaqti (ko'pi bilan) | Taxminiy reyting |
|---|---|---|
| Yangi boshlovchi | 0.2 s | ~500 |
| Havaskor | 0.3 s | ~800 |
| O'rta | 0.5 s | ~1100 |
| Tez | 0.5 s | ~1650 |
| **Kuchli** (standart) | 1 s | ~1850 |
| Usta | 2 s | ~2050 |
| **Maksimal** | 5 s | ~2200 |

Yurish aniq bo'lsa bot vaqtning kichik qismini ishlatadi, vaziyat o'zgarib tursa ko'proq o'ylaydi.
"Raqib vaqtida o'ylash" yoqilgan bo'lsa ("Tez" va undan yuqori darajalarda hamda blitsda), bot siz yurishni
kiritguningizcha hisoblab turadi va kutgan yurishi o'ynalsa darhol javob beradi.
Menyu → Tezlik testi telefon soniyasiga nechta pozitsiya hisoblashini ko'rsatadi.

## Dvigatel

O'zimiz yozgan dvigatel, tashqi kod ishlatilmagan:

- Qidiruv: alpha-beta, PVS, iterativ chuqurlashtirish, aspiration oynalar.
- 1.1 versiya: SEE (almashinuv hisobi) bilan yurish tartibi va kesish, counter-move, logarifmik LMR, razoring,
  baholash keshi, dona ro'yxatlari (tezroq yurish generatori va baholash).
- Transpozitsiya jadvali (32–64 ming yozuv).
- Kesish usullari: null-move, LMR, futility va late move pruning.
- Yurishlar tartibi: killer va history evristikalari.
- Shoh holatida chuqurlashtirish va quiescence qidiruvi.
- 1.3 versiya: qo'lda yozilgan baholash o'rniga kichik neyrotarmoq (res/net.bin, 117 KB): 4 shoh zonasi x 768 kirish,
  har tomonga 32 neyron, 8 chiqish. Ochiq Lichess bazasidagi (CC0) Stockfish tahlil qilgan 134,6 mln pozitsiyada
  o'qitilgan (tools/net). Faqat butun sonli hisob, har yurishda faqat o'zgargan donalar qayta hisoblanadi.
- 1.3 versiya: shoh holati yurish paytida hisoblanadi, yurishlar bosqichma-bosqich yaratiladi (hash yurishi, olishlar,
  tinch yurishlar), "improving" belgisi, history jarimasi, chuqurroq futility va late move pruning.
- 1.3 versiya: moslashuvchan vaqt va raqib vaqtida o'ylangan vaqtni hisobga olish (ponder hit).
- 1.2 versiya: katta debyut kitobi (res/book.bin, 155 KB): 19 456 pozitsiya, 22 099 yurish.
  Manba: lichess-org/chess-openings ro'yxatidagi 3 865 ta nomli debyut liniyasi (CC0).
  Har bir pozitsiya kompyuterda o'z dvigatelimizning chuqur qidiruvi bilan tekshirilgan (300 ming tugun):
  eng yaxshi yurishdan 30 santipiyondan ko'p yutqazadigan nazariy yurishlar olib tashlangan (2 723 ta),
  har bir liniya oxiridan yana 4 yarim yurish dvigatel o'yini bilan davom ettirilgan.
  Qidiruv pozitsiya bo'yicha bo'ladi, shuning uchun yurishlar tartibi boshqacha bo'lsa ham kitob topadi.
  Kitob yurishi deyarli vaqt sarflamaydi, shu sababli blitsda tejalgan vaqt o'rta o'yinga qoladi.
  Qayta yig'ish: tools/book/BookGen.java (izohda buyruq yozilgan).

## STATUS

**VERIFIED**
- 1.3 dvigateli 1.2 ga qarshi sekin (interpretator) rejimda: 1.3 yurishga o'rtacha 65 ms, 1.2 esa 169 ms ishlatganda
  80 o'yinda +53 =17 −10 (76,9%, taxminan +209 Elo); juda qisqa vaqtda (35 ms va 46 ms) 240 o'yinda +183 =26 −31 (81,7%).
- Tarmoqning xatosi tekshiruv pozitsiyalarida eski baholashnikidan 39% kam (0,0104 va 0,0171).
- Tarmoqning bosqichma-bosqich hisobi noldan hisoblash bilan bir xil (EngineTest).
- Yangi yurish generatori eskisi bilan solishtirildi: 463 933 pozitsiya, 0 farq.
- Tuzatilgan xato: 1.2 va undan oldingi versiyada bot yurishi bilan bir lahzada tugma bosilsa, to'xtatish buyrug'i yo'qolib,
  bot cheksiz o'ylab qolishi mumkin edi. Endi test bor (EngineTest: early stop / early ponder hit).
- Yakka shohga qarshi ruh, farzin va ikki fil bilan mot qilinadi (EngineTest).
- 1.2 baholashi 1.1 ga qarshi sekin (interpretator) rejimda, yurishga 150 ms: 60 o'yinda +27 =13 −20 (55,8%, taxminan +40 Elo).
- Kitob: 3 865 nazariy liniyaning hamma 37 700 pozitsiyasida kitob yurish beradi, berilgan yurish har doim qonuniy (EngineTest).
- 1.1 dvigateli eski 1.0 ga qarshi: bir xil tugun soni — 60 o'yinda 61,7%; sekin (interpretator) rejimda bir xil vaqt — 60 o'yinda +35 =11 −14 (67,5%, taxminan +127 Elo).
- Perft: 6 ta standart pozitsiyada natijalar to'g'ri.
- Yurish generatori va SAN yozuvi python-chess bilan solishtirildi: 43 622 pozitsiya, 1,3 mln yurish, 0 ta farq.
- 7 ta taktik masala yechildi.
- Darajalar ketma-ketligi (1.0 versiyada): qo'shni darajalar o'zaro 30 tadan o'yin o'ynadi, har safar yuqori daraja aniq yutdi.
- O'zaro o'ynalgan o'yinlar python-chess bilan tekshirildi: hamma yurish qonuniy, natijalar to'g'ri.
- Class fayllar faqat CLDC 1.1 va MIDP 2.0 API'laridan foydalanadi (avtomatik tekshiruv).
- Class versiyasi 47, StackMap preverify qilingan. Kengaytirilgan freymlar JVM'ning qat'iy tekshiruvchisidan o'tdi.
- MIDP emulyatorida ilovaning o'zi sinaldi (UiTest): tugmalar, sensor, menyular, piyodaning aylanishi, mot, qaytarish, maslahat, saqlash va qayta tiklash, 5 xil ekran o'lchami.

**IMPLEMENTED-UNVERIFIED**
- Haqiqiy Nokia C2-01'da ishga tushirib ko'rilmagan.
- Neyrotarmoq telefonda taxminan 200 KB xotira oladi. Sig'masa oddiy baholash ishlatiladi va bot ancha kuchsiz o'ynaydi —
  bu telefonda sinalmagan.
- Kitob telefonda birinchi bot yurishida xotiraga (155 KB) yuklanadi va debyutdan chiqqach bo'shatiladi.
  Xotira yetmasa kitob jimgina o'chadi va bot o'ylab o'ynaydi — bu telefonda sinalmagan.
- Telefondagi tezlik va shunga ko'ra o'yin kuchi noma'lum. Kompyuterda dvigatel 3 soniyada 14-chuqurlikka yetadi. Aniq tezlikni Menyu → Tezlik testi ko'rsatadi.

**NOT-IMPLEMENTED**
- O'yinni PGN'ga eksport qilish.
- Endshpil bazalari (tablebase) — telefon xotirasi yetmaydi.

## Manbadan yig'ish

Faqat JDK va python3 kerak:

```
./build.sh                 # build/dist/Shaxmat.jar va Shaxmat.jad
```

Testlar `test/` papkasida. `tools/Preverify.java` — o'zimiz yozgan Java ME preverifier.

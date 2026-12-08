# Sarala

Sarala — maishiy chiqindini suratdan tanish va uni saralashga yordam beradigan o‘zbekcha Android ilova. Kamera, galereya yoki tayyor namuna orqali bitta buyumni tahlil qilish mumkin. Android 9 (API 28) yoki yangiroq versiya kerak.

[UNEP hisobotida](https://www.unep.org/ietc/resources/report/global-waste-management-outlook-2024) dunyodagi yillik maishiy chiqindi hajmi 2050-yilga borib 3,8 milliard tonnaga yetishi mumkinligi prognoz qilingan. Sarala uyda yoki o‘quv mashg‘ulotida chiqindini material bo‘yicha ajratishga yordam beradi.

## Ishlatish

1. APK faylini Android qurilmasiga yuklab oling va o‘rnating.
2. **Suratga olish**, **Galereya** yoki **Namuna bilan sinash** tugmasidan foydalaning.
3. Buyumni markazga qo‘ying. Ilova eng yuqori uchta model ballini, yetarli ball chiqqanda esa material bo‘yicha tavsiyani ko‘rsatadi.

Karton, shisha, metall, qog‘oz, plastik va boshqa chiqindi taniladi. Tahlil uchun model, yorliqlar va namuna APK ichiga joylangan. Ilova internet ruxsatini so‘ramaydi va suratni tahlil qilish uchun qurilmadan uzatmaydi.

Model balli o‘lchangan ishonchlilik darajasi emas. Eng katta ball 60 foizdan past yoki ikkinchi natijadan 15 foiz punktga kamroq farq qilsa, ilova materialni noaniq deb ko‘rsatadi. Model bitta buyumga mo‘ljallangan. TrashNet suratlarining aksariyati oddiy fonda olingan, shuning uchun real muhitda natijalar farq qilishi mumkin. Mahalliy qabul punkti qoidalariga va buyumdagi belgilarga qarang.

TrashNet test bo‘limida model 379 suratdan 322 tasini to‘g‘ri tasnifladi (85,0%). Toifalar bo‘yicha natijalar [baholash faylida](tools/metrics.json) keltirilgan.

## EfficientNet kompyuter ko‘rishda

[EfficientNet maqolasida](https://proceedings.mlr.press/v97/tan19a.html) tarmoq chuqurligi, kanallar kengligi va kirish tasviri o‘lchamini birgalikda masshtablash usuli taqdim etilgan. Sarala oilaning boshlang‘ich B0 variantidan foydalanadi. ImageNet’da o‘qitilgan asosiy tarmoq 224 × 224 RGB tasvirni 1 000 ta chiqish qiymatiga aylantiradi. Sarala shu qiymatlardan oltita chiqindi toifasini bashorat qiladigan chiziqli qatlamni [TrashNet](https://github.com/garythung/trashnet) suratlarida o‘qitadi.

Android markaziy kvadratni kesadi va ImageNet bo‘yicha normallashtirilgan RGB tasvirni LiteRT modeliga uzatadi. Asosiy model vaznlari INT8 formatida siqilgan, kirish va chiqishlar `float32`. Chiziqli qatlam telefonda CPU orqali ishlaydi va ballar `softmax` yordamida hisoblanadi. Ilova bilan tarqatiladigan namuna TrashNet test bo‘limidan olingan.

## Yig‘ish

JDK 17, Android SDK Platform 35 va SDK Build Tools o‘rnating. Android Studio loyihani ochganda SDK manzilini sozlaydi. Terminalda SDK manzilini `ANDROID_HOME` orqali ko‘rsatish mumkin.

```sh
./gradlew :app:assembleDebug
```

O‘rnatiladigan APK `app/build/outputs/apk/debug/app-debug.apk` manziliga yoziladi. Tayyor APK standart debug kaliti bilan imzolanadi.

## Modelni qayta o‘qitish

Python 3.12 muhitida `ai-edge-litert==1.4.0`, `numpy==1.26.4` va `pillow==11.3.0` paketlarini o‘rnating. [TrashNet arxivini](https://raw.githubusercontent.com/garythung/trashnet/master/data/dataset-resized.zip) va [EfficientNet-B0 LiteRT faylini](https://huggingface.co/litert-community/efficientnet_b0/resolve/main/efficientnet_b0_weight_only_wi8_afp32.tflite) yuklab oling.

```sh
python tools/train.py /manzil/dataset-resized.zip /manzil/efficientnet_b0_weight_only_wi8_afp32.tflite
```

Skript toifalar bo‘yicha qatlamlangan o‘qitish, validatsiya va test bo‘limlarini yaratadi. O‘qitish suratlarining akslantirilgan nusxalaridan ham foydalanadi. LiteRT modeli va eksport qilingan chiziqli qatlamni test bo‘limida tekshiradi. Natijalar, xatolik matritsasi hamda SHA-256 qiymatlari `tools/metrics.json` fayliga yoziladi. Matritsada qatorlar haqiqiy, ustunlar bashorat qilingan toifalarni bildiradi. Tartibni `labels` maydonidan ko‘rish mumkin.

TrashNet ma’lumotlari va namuna mualliflari — Gary Thung va Mindy Yang. [TrashNet MIT litsenziyasi](https://github.com/garythung/trashnet/blob/master/LICENSE).

Asosiy model TorchVision vaznlaridan LiteRT formatiga o‘girilgan. [EfficientNet-B0 model kartasi](https://huggingface.co/litert-community/efficientnet_b0) · [TorchVision BSD litsenziyasi](https://github.com/pytorch/vision/blob/main/LICENSE).

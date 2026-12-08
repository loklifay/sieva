<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset=".github/logo-white.png">
  <img src=".github/logo-black.png" width="128" height="128" alt="Sieva">
</picture>

# Sieva

**Находит дубликаты фотографий в галерее и помогает оставить лучшую копию.**<br>
Идентичные файлы, одна и та же картинка в разных файлах и просто похожие кадры. Всё на телефоне.

[![Latest release](https://img.shields.io/github/v/release/loklifay/sieva?style=for-the-badge&labelColor=2f2f36&include_prereleases&label=release&color=8b5cf6)](https://github.com/loklifay/sieva/releases/latest)
[![License: GPL-3.0-or-later](https://img.shields.io/badge/license-GPL--3.0--or--later-f97316?style=for-the-badge&labelColor=2f2f36)](LICENSE)
![Android 8+](https://img.shields.io/badge/Android-8%2B-3DDC84?style=for-the-badge&labelColor=2f2f36&logo=android&logoColor=white)
<br>
[![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose)

[**Скачать**](#скачать) · [Возможности](#что-умеет) · [Как это работает](#как-ищутся-дубликаты) · [Приватность](#приватность)

[English](README.md) · **Русский**

<picture>
  <source media="(prefers-color-scheme: dark)" srcset=".github/preview-dark.webp">
  <img src=".github/preview-light.webp" width="100%" alt="Sieva: настройка поиска, найденные дубликаты, настройки и режим разницы">
</picture>

</div>

---

## <picture><source media="(prefers-color-scheme: dark)" srcset=".github/icons/dark/sparkles.svg"><img src=".github/icons/light/sparkles.svg" width="24" height="24" align="absmiddle" alt=""></picture>&nbsp;Что умеет

<picture><source media="(prefers-color-scheme: dark)" srcset=".github/icons/dark/copy.svg"><img src=".github/icons/light/copy.svg" width="18" height="18" align="top" alt=""></picture> **Идентичные файлы**<br>
Побайтовые копии: фото, которое мессенджер сохранил дважды, вернувшаяся резервная копия, забытая загрузка.

<picture><source media="(prefers-color-scheme: dark)" srcset=".github/icons/dark/file-image.svg"><img src=".github/icons/light/file-image.svg" width="18" height="18" align="top" alt=""></picture> **Та же картинка в другом файле**<br>
Файлы, которые различаются байтами, но не пикселями (например, копия без метаданных), отличаются от просто похожих.

<picture><source media="(prefers-color-scheme: dark)" srcset=".github/icons/dark/images.svg"><img src=".github/icons/light/images.svg" width="18" height="18" align="top" alt=""></picture> **Похожие кадры**<br>
Уменьшенные, пересжатые и слегка отредактированные копии, серии снимков — сгруппированные по тому, насколько они похожи. Строгость задаёте вы, от 50 до 100 процентов.

<picture><source media="(prefers-color-scheme: dark)" srcset=".github/icons/dark/star.svg"><img src=".github/icons/light/star.svg" width="18" height="18" align="top" alt=""></picture> **Подсказывает, что оставить**<br>
Из идентичных — самый маленький файл, из похожих — самый крупный кадр. Одним касанием выбрать всё, кроме лучшей копии, или оставить самую новую либо самую старую в каждой группе.

<picture><source media="(prefers-color-scheme: dark)" srcset=".github/icons/dark/blend.svg"><img src=".github/icons/light/blend.svg" width="18" height="18" align="top" alt=""></picture> **Сравнить перед удалением**<br>
Полноэкранный просмотр с зумом, листание копий свайпом, отличия от лучшей копии и режим разницы, подсвечивающий каждый изменившийся пиксель.

<picture><source media="(prefers-color-scheme: dark)" srcset=".github/icons/dark/trash-2.svg"><img src=".github/icons/light/trash-2.svg" width="18" height="18" align="top" alt=""></picture> **Удаляет аккуратно**<br>
Через системное подтверждение Android: в корзину на Android 11 и новее или навсегда. Предупреждает, если группа исчезнет целиком.

<picture><source media="(prefers-color-scheme: dark)" srcset=".github/icons/dark/eye-off.svg"><img src=".github/icons/light/eye-off.svg" width="18" height="18" align="top" alt=""></picture> **Помнит ваши поправки**<br>
Отметьте кадр как «не дубликат» или скройте группу похожих — следующее сканирование это учтёт.

<picture><source media="(prefers-color-scheme: dark)" srcset=".github/icons/dark/folder-open.svg"><img src=".github/icons/light/folder-open.svg" width="18" height="18" align="top" alt=""></picture> **Только нужные альбомы**<br>
Вся галерея, только некоторые альбомы или всё, кроме нескольких. Мелкие файлы вроде иконок и миниатюр можно отсечь по размеру.

<picture><source media="(prefers-color-scheme: dark)" srcset=".github/icons/dark/bell.svg"><img src=".github/icons/light/bell.svg" width="18" height="18" align="top" alt=""></picture> **Сканирует в фоне**<br>
Можно выйти из приложения — сканирование продолжится, прогресс виден в уведомлении, а оно ведёт к результатам.

<picture><source media="(prefers-color-scheme: dark)" srcset=".github/icons/dark/database-zap.svg"><img src=".github/icons/light/database-zap.svg" width="18" height="18" align="top" alt=""></picture> **Быстрее во второй раз**<br>
Неизменившиеся фото не читаются заново. Кэш можно выключить — тогда ничего не хранится.

<picture><source media="(prefers-color-scheme: dark)" srcset=".github/icons/dark/sun-moon.svg"><img src=".github/icons/light/sun-moon.svg" width="18" height="18" align="top" alt=""></picture> **Спокойный вид**<br>
Монохромный интерфейс, светлая или по-настоящему чёрная тёмная тема и две иконки на выбор.

Интерфейс на 19 языках: английском, арабском, бирманском, вьетнамском, испанском, индонезийском,
китайском (упрощённом), корейском, немецком, персидском, польском, португальском (европейском),
русском, турецком, украинском, урду, французском, хинди и японском. Язык можно выбрать для одной
Sieva, в её настройках. Носители вычитали только английский и русский: если перевод звучит странно,
исправление приветствуется (см. [CONTRIBUTING](CONTRIBUTING.md)).

## <picture><source media="(prefers-color-scheme: dark)" srcset=".github/icons/dark/scan-search.svg"><img src=".github/icons/light/scan-search.svg" width="24" height="24" align="absmiddle" alt=""></picture>&nbsp;Как ищутся дубликаты

Четыре ступени, каждая дешевле следующей, поэтому большинство фото до дорогих не доходит:

| Ступень | Что делает | Что находит |
| --- | --- | --- |
| Размер | Файл с уникальным размером не может быть точной копией и для этой проверки не читается | |
| Хеш содержимого | XXH64 оригинальных байт, группировка по размеру и хешу | Идентичные файлы |
| Перцептивный хеш | Яркость 32×32, 2D DCT, низкочастотный блок 16×16 против своей медианы: 256 бит. BK-дерево находит соседей в пределах выбранного расстояния | Похожие кадры |
| Пиксели | Группа похожих с нулевым расстоянием, у которой совпали декодированные пиксели | Ту же картинку в другом файле |

Похожие собираются вокруг одного представителя, а не цепочкой A→B→C, и портретный кадр никогда не
попадает в группу к альбомному. Движок — чистый Kotlin без Android, модуль
[`engine`](engine/src/main/kotlin/dev/loklifay/sieva/engine), тестируется на JVM.

## <picture><source media="(prefers-color-scheme: dark)" srcset=".github/icons/dark/download.svg"><img src=".github/icons/light/download.svg" width="24" height="24" align="absmiddle" alt=""></picture>&nbsp;Скачать

Сборки — на странице [Releases](https://github.com/loklifay/sieva/releases/latest). Нужен Android 8.0
или новее. Каждый релиз собирается и подписывается GitHub Actions из своего тега, рядом с APK лежат
`SHA256SUMS.txt` и маппинг R8. Версия — дата сборки: `v2026.12.8`.

<details>
<summary><picture><source media="(prefers-color-scheme: dark)" srcset=".github/icons/dark/hammer.svg"><img src=".github/icons/light/hammer.svg" width="18" height="18" align="absmiddle" alt=""></picture>&nbsp;<b>Сборка из исходников</b></summary>

<br>

Нужен Android SDK. JDK, на котором работает Gradle (21), он скачает сам.

```sh
git clone https://github.com/loklifay/sieva
cd sieva
./gradlew :app:assembleDebug
```

Релизная сборка подписывается из Gradle-свойств `SIEVA_RELEASE_*` и без них не собирается.

Каждое изменение должно проходить
`./gradlew :app:compileDebugKotlin :app:detekt :app:testDebugUnitTest :engine:test :engine:detekt`.

</details>

## <picture><source media="(prefers-color-scheme: dark)" srcset=".github/icons/dark/shield-check.svg"><img src=".github/icons/light/shield-check.svg" width="24" height="24" align="absmiddle" alt=""></picture>&nbsp;Приватность

Sieva не запрашивает доступ к сети, поэтому не может ничего никуда отправить. Нет ни аккаунтов, ни
аналитики, ни рекламы. Фото читаются на устройстве. Там же Sieva хранит свои настройки, кэш хешей
(его можно выключить) и ваши поправки. Системная резервная копия Android, если она включена, забирает
только настройки.

Приложение просит доступ к фото, к их оригинальным байтам (на Android 10 и новее это же разрешение
открывает метаданные о месте съёмки — Sieva их не использует) и к уведомлениям на время сканирования. На
Android 8 и 9 оно просит ещё и запись в хранилище: без неё там нельзя удалить фото других приложений.
Ничего не удаляется без вашего подтверждения, а на Android 10 и новее — ещё и системного.

## <picture><source media="(prefers-color-scheme: dark)" srcset=".github/icons/dark/activity.svg"><img src=".github/icons/light/activity.svg" width="24" height="24" align="absmiddle" alt=""></picture>&nbsp;Состояние

Sieva делает один человек, и проверена она на небольшом наборе устройств. Шероховатости будут —
пожалуйста, [сообщайте о них](https://github.com/loklifay/sieva/issues/new/choose). Pull request
принимаются редко, поэтому сначала откройте issue, см. [CONTRIBUTING.md](CONTRIBUTING.md). Уязвимости —
через [SECURITY.md](SECURITY.md), не в трекер. Что изменилось в каждом релизе, написано в его заметках
на странице [Releases](https://github.com/loklifay/sieva/releases).

## <picture><source media="(prefers-color-scheme: dark)" srcset=".github/icons/dark/scale.svg"><img src=".github/icons/light/scale.svg" width="24" height="24" align="absmiddle" alt=""></picture>&nbsp;Лицензия

Copyright © 2026 loklifay. Sieva — свободная программа под
[GNU General Public License v3.0 или более поздней](LICENSE), см. [NOTICE](NOTICE). Компоненты, из
которых она собрана, перечислены в [THIRD-PARTY.md](THIRD-PARTY.md) и в приложении: Настройки ›
Лицензии открытого ПО. Вклад принимается на условиях [Contributor License Agreement](CLA.md), см.
[CONTRIBUTING.md](CONTRIBUTING.md).

---

<div align="center">
<sub>Сделано на Kotlin и Compose — для галерей, которые разрастались по одной копии.<br>
Если Sieva освободила вам место, ⭐ поможет другим её найти.</sub>
</div>

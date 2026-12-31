# Google Play — пошагово

Для Play собирается отдельная версия **play** (файл `android-pkill-play.aab` в артефактах каждой сборки GitHub Actions). Это та же обычная версия, но без кнопки «Установить APK через adb» (Play запрещает приложениям обновляться в обход Play) и без автонажатия.

## 1. Аккаунт разработчика

1. https://play.google.com/console → создать аккаунт разработчика: **личный** (Personal) или **организации** (Organization).
   - Личный: страна — Румыния, карта ЕС, документ — румынский паспорт или ID. Нужен закрытый тест: 12 тестировщиков × 14 дней (шаг 4).
   - Организация (например, OtSec, если она зарегистрирована): нужен номер D-U-N-S компании, проверка дольше, но теста 12×14 нет.
2. Взнос $25, один раз.
3. Пока приложение бесплатное, публично достаточно страны и города.

## 2. Ключ подписи — важно сделать правильно

При первом выпуске Play спросит про App signing. Выбери **«Use your own key» → «Export and upload a key from Java keystore»** и загрузи наш ключ выпуска (тот же, что лежит в секретах GitHub) через их инструмент PEPK. Тогда версия из Play подписана тем же ключом, что и GitHub-версия, и они ставятся друг поверх друга. Если оставить ключ Google, версии из Play и с GitHub будут несовместимы.

## 3. Карточка приложения (Store listing)

Всё лежит в `fastlane/metadata/android/`:
- название — `title.txt`, краткое описание — `short_description.txt`, полное — `full_description.txt` (en-US и ru-RU);
- иконка 512×512 — `images/icon.png`; баннер 1024×500 — `en-US/images/featureGraphic.png`;
- скриншоты: нужно 2–8 штук с телефона (главная, ОЗУ, папки, процессы, сеть).
- Категория: **Tools**. Политика конфиденциальности: `https://github.com/sergmudrea/android-pkill/blob/main/PRIVACY.md`.

## 4. Закрытый тест (только для личного аккаунта)

Testing → Closed testing → создать трек, загрузить `android-pkill-play.aab`, добавить список из 12+ адресов Gmail. Тестировщики открывают ссылку, нажимают «Стать тестировщиком» и ставят из Play. Они должны оставаться в тесте 14 дней подряд; новые сборки посреди теста лучше не заливать. Потом — Apply for production и ответы на вопросы о тесте.

## 5. Формы в App content — готовые ответы

**Data safety:** «Does your app collect or share any of the required user data types?» → **No**. Данные хранятся только на устройстве и удаляются вместе с приложением.

**Ads:** No. **Target audience:** 18+. **Content rating:** опросник IARC — утилита, ничего из списка.

**Декларации чувствительных разрешений (самое рискованное место):**

| Разрешение | Что писать | Риск |
|---|---|---|
| QUERY_ALL_PACKAGES | Core function: task manager / device management — shows which installed app owns each running process and lets the user set per-app rules. Targeted `<queries>` cannot work because any installed app may run a process. | средний |
| MANAGE_EXTERNAL_STORAGE | Storage analyzer: weighs every folder of shared storage, finds large and duplicate files and leftovers of uninstalled apps; deletes only after user confirmation. MediaStore/SAF cannot give folder sizes and non-media files. | **высокий**: у Google разрешены файловые менеджеры, бэкап, антивирус, поиск файлов. Если откажут — убираем это разрешение из версии play (раздел «Папки» там будет работать только через adb). |
| VpnService (фаервол и просмотр пакетов) | Local per-app firewall ("No internet") and on-device packet viewer for apps the user selects; no traffic is routed to any server. Отдельная декларация VPN. | средний |
| FOREGROUND_SERVICE_SPECIAL_USE | Continuous on-device monitoring of process starts that the user turns on, with a persistent notification. Нужно видео ~30 с, как включается монитор. | средний |
| PACKAGE_USAGE_STATS, WRITE_SECURE_SETTINGS, REQUEST_DELETE_PACKAGES | Обычно без отдельной формы; WRITE_SECURE_SETTINGS выдаёт сам пользователь через adb. | низкий |

**Чего избегать в карточке:** «ускоритель», «бустер», «ускорит телефон», «очистка ОЗУ ускорит работу» — Play отклоняет вводящие в заблуждение обещания. В наших текстах этого нет.

## 6. Если отклонят

Придёт письмо с пунктом правил. Чаще всего дело в одном разрешении — убираем его из версии play и подаём снова. В Play Console → Policy status можно подать апелляцию с объяснением.

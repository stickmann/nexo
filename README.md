# Nexo VPN

Android-клиент для прокси-подписок на базе **Xray-core**, похожий по функциям на Happ / v2rayNG.

## Возможности

- Протоколы: **VLESS** (включая REALITY и XTLS Vision), **VMess**, **Trojan**, **Shadowsocks**
- Транспорты: TCP (в т.ч. HTTP-обфускация), WebSocket, gRPC, HTTPUpgrade, XHTTP, mKCP; TLS / REALITY, uTLS-отпечатки
- **Подписки**: импорт по URL, автообновление, заголовки панелей (`profile-title`, `subscription-userinfo`,
  `profile-update-interval`, `support-url`, `announce`) — карточка с трафиком, датой окончания и кнопкой поддержки.
  Размер ответа ограничен 2 МиБ, число поддерживаемых профилей — 500; превышение лимита отклоняется целиком.
  Передача `x-hwid` и сведений об устройстве отключена по умолчанию и включается отдельным согласием в настройках. При перенаправлении эти заголовки не передаются на другой origin; HTTPS-подпискам запрещён downgrade на HTTP.
- Импорт: из буфера обмена, по QR-коду, через «Поделиться», по deep link `nexo://add/<ссылка>`; внешние ссылки требуют подтверждения перед импортом и загрузкой подписки
- Системный VPN (TUN, обрабатывается самим Xray), без root
- Проверка задержки всех серверов, автовыбор самого быстрого
- Маршрутизация: глобально / обход локальных сетей / обход РФ (geoip:ru + домены .ru/.su/.рф)
- Раздельное туннелирование по приложениям (только выбранные / все кроме выбранных)
- Плитка в шторке быстрых настроек, уведомление с кнопкой «Отключить», поддержка Always-on VPN
- Скорость скачивания и отдачи, таймер соединения

## Сборка

Нужны JDK 17 и Android SDK (platform 35).

```bash
./scripts/fetch-deps.sh      # скачивает libv2ray.aar и geoip/geosite
./gradlew assembleRelease    # APK в app/build/outputs/apk/release/
```

Или запушьте репозиторий на GitHub: workflow `.github/workflows/build.yml` соберёт APK
и приложит его к запуску в разделе **Actions → Artifacts**.

Release-сборка подписана debug-ключом. Перед публикацией подключите свой keystore в `app/build.gradle.kts`.

## Тесты

```bash
./gradlew testDebugUnitTest          # слой 1: логика на JVM (Robolectric), секунды
./gradlew connectedDebugAndroidTest  # слой 2: на подключённом телефоне/эмуляторе
```

В CI (`.github/workflows/tests.yml`) второй слой запускается на эмуляторах Android 7, 10, 13 и 15.
Рядом с эмулятором поднимается тестовый Xray-сервер (`scripts/ci/start-test-server.sh`) с шестью
протоколами. Тесты подключают VPN через кнопку и проверяют, что трафик действительно проходит через
сервер: адрес 198.18.0.1 доступен только со стороны тестового сервера. Также проверяются загрузка
подписки и пинг. Без аргумента `e2eLinks` сетевые тесты пропускаются, поэтому локально проходят
только проверки интерфейса и ядра. При падении в артефакты попадают отчёт, logcat и скриншот.

## Структура

```
app/src/main/java/app/nexo/vpn/
├── NexoApp.kt                  инициализация хранилища и ядра
├── data/
│   ├── Models.kt               сервер, подписка, настройки
│   ├── Store.kt                хранение состояния (JSON)
│   ├── LinkParser.kt           vless:// vmess:// trojan:// ss:// + base64-подписки
│   └── SubscriptionFetcher.kt  загрузка подписок и их метаданных
├── core/
│   ├── XrayConfigBuilder.kt    генерация конфигурации Xray
│   └── Geo.kt                  geo-файлы
├── vpn/
│   ├── NexoVpnService.kt       VpnService + ядро Xray (TUN)
│   └── VpnTileService.kt       плитка быстрых настроек
└── ui/                         Jetpack Compose: главная, серверы, настройки, выбор приложений
```

## Свои настройки

- Название и пакет: `app/build.gradle.kts` (`applicationId`), `res/values/strings.xml`
- Цвета: `ui/Theme.kt`
- Чтобы встроить подписку своего сервиса по умолчанию, добавьте её в `MainViewModel.init`.

# Nexo

Android-клиент для прокси-подписок на базе **Xray-core**, похожий по функциям на Happ / v2rayNG.

Поддерживаются Android 10 и новее.

## Возможности

- Протоколы: **VLESS** (включая REALITY и XTLS Vision), **VMess**, **Trojan**, **Shadowsocks**
- Транспорты: TCP (в т.ч. HTTP-обфускация), WebSocket, gRPC, HTTPUpgrade, XHTTP, mKCP; TLS / REALITY, uTLS-отпечатки
- **Подписки**: импорт по URL, автообновление, заголовки панелей (`profile-title`, `subscription-userinfo`,
  `profile-update-interval`, `support-url`, `announce`) — карточка с трафиком, датой окончания и кнопкой поддержки.
  Размер ответа ограничен 2 МиБ, число поддерживаемых профилей — 500; превышение лимита отклоняется целиком.
  Провайдеру подписки всегда передаются `x-hwid` (Android ID), модель и версия Android — для лимита устройств, как в Happ; отключить это нельзя. При перенаправлении эти заголовки не передаются на другой origin; HTTPS-подпискам запрещён downgrade на HTTP.
- **Маршрутизация от провайдера**: профиль в формате Happ (ключ `routing` подписки — ссылка `happ://routing/add/<base64>`
  или JSON; `routing-enable` включает и выключает его). Профиль заменяет режим маршрутизации пользователя для серверов
  этой подписки: группы block/direct/proxy в порядке `routeorder`, `domainstrategy`, DNS remote/domestic и `dnshosts`.
  Если в очередном ответе ключа нет, профиль сохраняется. В настройках правила провайдера можно отключить.
  Не переносятся FakeDNS и адреса geo-файлов (используются встроенные), записи `regexp:` и `ext:` отбрасываются.
- Импорт: из буфера обмена, по QR-коду, через «Поделиться», по deep link `nexo://add/<ссылка>`; внешние ссылки требуют подтверждения перед импортом и загрузкой подписки
- Системный VPN (TUN, обрабатывается самим Xray), без root
- Проверка задержки всех серверов, автовыбор самого быстрого
- Раздельное туннелирование по приложениям (только выбранные / все кроме выбранных); режим «только выбранные» не запускается с пустым или устаревшим списком, чтобы случайно не отправить через VPN трафик всех приложений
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

### Подпись release-сборки

Ключ в репозитории не хранится. Создайте его один раз и сохраните в надёжном месте: без него
нельзя будет выпускать обновления приложения.

```bash
keytool -genkeypair -v -keystore nexo-release.jks -alias nexo -keyalg RSA -keysize 4096 -validity 10000
```

Для сборки в GitHub Actions добавьте секреты репозитория (Settings → Secrets and variables → Actions):
`NEXO_KEYSTORE_BASE64` (результат `base64 -w0 nexo-release.jks`), `NEXO_KEYSTORE_PASSWORD`,
`NEXO_KEY_ALIAS`, `NEXO_KEY_PASSWORD`. Для локальной сборки задайте те же значения через переменные
окружения (`NEXO_KEYSTORE_FILE` — путь к файлу) или `~/.gradle/gradle.properties`
(`nexo.keystore.file`, `nexo.keystore.password`, `nexo.key.alias`, `nexo.key.password`).

Без ключа release-APK собирается неподписанным. Для проверки на телефоне используйте debug-APK
(артефакт `nexo-vpn-debug-for-testing`).

Release-сборка минифицируется R8 (правила в `app/proguard-rules.pro`); в CI её копия с отладочной
подписью проверяется на эмуляторах (`scripts/ci/r8-smoke.sh`). Подписки в release загружаются только
по HTTPS; HTTP разрешён лишь в debug-сборке для тестов.

## Тесты

```bash
./gradlew testDebugUnitTest          # слой 1: логика на JVM (Robolectric), секунды
./gradlew connectedDebugAndroidTest  # слой 2: на подключённом телефоне/эмуляторе
```

В CI (`.github/workflows/tests.yml`) второй слой запускается на эмуляторах Android 10, 12, 13 и 15.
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
│   ├── Models.kt               сервер, подписка, настройки, политика кнопки продления
│   ├── Store.kt                хранение состояния (JSON через AtomicFile, с восстановлением при сбое)
│   ├── LinkParser.kt           vless vmess trojan ss socks wireguard hysteria2, JSON-конфиги
│   ├── SubscriptionFetcher.kt  загрузка подписок (HTTPS, лимиты, перенаправления)
│   ├── SubscriptionMeta.kt     параметры подписки от провайдера
│   ├── RoutingProfile.kt       профиль маршрутизации провайдера (формат Happ)
│   └── MetaParams.kt           разбор параметров из заголовков и тела подписки
├── core/
│   ├── XrayConfigBuilder.kt    генерация конфигурации Xray (маршрутизация, «Обход РФ»)
│   └── Geo.kt                  потокобезопасная установка geo-файлов
├── vpn/
│   ├── NexoVpnService.kt       VpnService + ядро Xray (TUN)
│   └── VpnTileService.kt       плитка быстрых настроек
├── update/
│   └── Updater.kt              обновление приложения из GitHub Releases
└── ui/                         Jetpack Compose: главная, серверы, настройки, выбор приложений;
                                CountryFlags.kt — флаги стран по имени сервера
```

## Свои настройки

- Название и пакет: `app/build.gradle.kts` (`applicationId`), `res/values/strings.xml`
- Цвета: `ui/Theme.kt`
- Чтобы встроить подписку своего сервиса по умолчанию, добавьте её в `MainViewModel.init`.

### Обновление внутри приложения

Release-сборка при запуске (не чаще раза в 12 часов) и по кнопке «Проверить обновления» в настройках
запрашивает последний релиз в GitHub Releases. Если версия новее, приложение показывает описание,
скачивает APK под архитектуру телефона, сверяет контрольную сумму и открывает системный установщик.
Android установит обновление, только если оно подписано тем же ключом.

Выпуск новой версии — тег вида `vX.Y.Z`:

```bash
git tag v1.0.1
git push origin v1.0.1
```

Workflow `Release` соберёт подписанные APK (versionCode = X·10000 + Y·100 + Z) и опубликует релиз.

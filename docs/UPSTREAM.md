# JacRed upstream · 25 ноября 2026

Исследованный commit: 5680a312546f002fa5afba6f81b918f17f4dc721, https://github.com/jacred-fdb/jacred/tree/5680a312546f002fa5afba6f81b918f17f4dc721 . Копия для исследования: ../research/jacred-5680a312546f . Лицензия upstream AGPL-3.0. Исходники C# в Android APK не компилируются и не копируются; формат и HTTP-контракты реализуются собственным мобильным движком.

- Сервер использует Microsoft.NET.Sdk.Web / net10.0. Локальный dotnet --list-sdks не вернул установленных SDK. Порт ASP.NET на Android пока не измерен; выбран небольшой самостоятельный прототип Kotlin/SQLite без libmpv и .NET runtime. Это не утверждение о технической невозможности .NET Android.
- FileDB JsonStream читает и пишет GZipStream + JSON, несмотря на расширение .bz у masterDb. Data/fdb/<MD5 path> — словари URL → TorrentDetails, gzip без обязательного расширения. masterDb — отдельный каталог, не записи раздач.
- TorrentDetails: title/name/originalname/trackerName/url/magnet/size/sizeName/sid/pir/quality/createTime/updateTime. size — байты; sid/pir в FileDB и текущем QueryTorrentsAsync — сиды/пиры (см. SetPeers и выборку). Документационный JSON-пример sid как строкового ID противоречит этому коду: клиент не использует произвольный sid как сиды без контекста.
- Поиск ID upstream использует внешний AllohaTitleResolver. Локальная FileDB сама по себе не содержит каталога KP/IMDb. В первом мобильном прототипе локальный поиск — по названиям; ID доступны в онлайн-режиме.
- Native: GET /api/v1.0/torrents?search=; Jackett: GET /api/v2.0/indexers/all/results?query=. Ключ X-Api-Key. Каталог /api/v1.0/trackers.
- sync/conf version=2, поле fbd; sync/fdb/torrents?time=-1&start=-1 выдаёт collections Key/Value(fileTime,torrents), nextread. Сокращённые записи sid/pir не должны затирать полные данные. Полный sync ещё требует отдельной реализации удаления/пагинации и индексов.
- Официальный jacred.sh ссылается на https://sync.jacred.stream/latest.tar.zst.zip . Архив может быть ZIP с tar.zst или сырым tar.zst. HEAD 25 ноября: HTTP 404. Это не рабочий предзагруженный источник и не повод скачивать произвольную замену.
- Пробы из окружения 25 ноября: jac.red/api/v1.0/trackers → HTTP 200, 24 имени; sync.jacred.stream/sync/conf → HTTP 200, version 2, count 471873 (это не проверенный размер/число всех раздач). Запросы поиска kp178707 и sync/fdb/torrents?time=-1 → HTTP 403. Доступ пользователя/его ключей/VPN отдельно не проверен.

Основные первичные источники: Infrastructure/Persistence/JsonStream.cs; FileDB/FileDB.MasterDb.cs; FileDB/FileDB.Metadata.cs; Models/Details/TorrentBaseDetails.cs; Application/Search/TorrentQueryService.cs; Controllers/SyncController.cs; docs/installation.mdx; docs/concepts/sync.mdx.


## Мобильный читатель 0.1.1

TAR/raw tar.zst/ZIP→tar.zst реализованы потоково. Zstandard: официальный zstd-jni Android AAR 1.5.7-7, https://github.com/luben/zstd-jni/tree/v1.5.7-7 , BSD; хеши в licenses/ZSTD-SOURCE.txt. JNI InputStream исходник проверен отдельно: src/main/native/jni_inputstream_zstd.c. Для тестов raw Zstandard frame сформирован независимо по RFC 8878, https://www.rfc-editor.org/rfc/rfc8878.html . Работа с настоящим большим снимком пока не подтверждена. Кеширование .torrent/резюмирование и sync v2 ещё не включены.

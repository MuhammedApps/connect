# Connect Protokolü v1

## 1. Keşif (UDP 47800)
Bilgisayar 3 saniyede bir yayın (broadcast) yapar ve sorgulara tekil yanıt verir:

    {"app":"connect","v":1,"id":"<uuid>","name":"<ad>","port":47801}

Telefon sorgusu: `{"app":"connect","v":1,"probe":true}`

Keşif paketleri **güvenilmez** kabul edilir; kimlik yalnızca TLS ile doğrulanır.

## 2. Taşıma (TCP 47801 + TLS 1.2/1.3)
- TCP bağlantısını **telefon** açar.
- TLS rolleri ters çevrilir: **telefon TLS sunucusu**, bilgisayar TLS istemcisidir.
  Böylece iki taraf da karşı tarafın sertifikasını alır (karşılıklı TLS).
- Sertifikalar cihazda üretilen kendinden imzalı EC P-256 sertifikalarıdır.
  Güven, CA ile değil eşleştirmede kaydedilen SHA-256 parmak iziyle kurulur.

## 3. Çerçeve
    uint32 uzunluk (BE) | uint8 tür | yük
`uzunluk` tür baytını da kapsar, en fazla 1 MiB.
- tür 0: UTF-8 JSON, `"t"` alanı mesaj adıdır.
- tür 1: dosya parçası: `uint32 tid | veri`.

## 4. El sıkışma ve eşleştirme
1. İki taraf `hello {v,id,name,dtype,paired}` gönderir.
2. Telefon: `pair_request {commit = hex(SHA256(nonceA || fpA))}`
3. Bilgisayar: `pair_nonce {nonce = nonceB}`
4. Telefon: `pair_reveal {nonce = nonceA}`; bilgisayar taahhüdü doğrular.
5. Kod = `uint64(SHA256("connect-pair-v1" || fpA || fpB || nonceA || nonceB)[0..8]) mod 1000000`
6. Kullanıcı iki ekrandaki kodu karşılaştırır; her taraf `pair_confirm` ya da `pair_reject` yollar.
7. Kayıt yalnızca hem yerel onay hem karşı onay varsa yapılır.

Taahhüt adımı, aradaki saldırganın aynı 6 haneli kodu deneyerek üretmesini engeller.
Eşleşmemiş bağlantıda eşleştirme, `hello`, `ping` dışındaki her mesaj yok sayılır.
Karşı taraf `paired:false` derse yerel eşleşme kaydı silinir. `unpair` eşleşmeyi kaldırır.

## 5. Mesajlar (yalnızca eşleşmiş cihazlar)
| Mesaj | Yön | Alanlar |
|---|---|---|
| `ping` / `pong` | iki yön | 10 sn'de bir; 35 sn sessizlikte bağlantı kapanır |
| `battery` | T→B | `level`, `charging` |
| `ring` | B→T | `on` |
| `clipboard` | iki yön | `text` |
| `link` | iki yön | `url` (yalnızca http/https) |
| `file_offer` | iki yön | `tid`, `name`, `size` |
| `file_accept` / `file_reject` | yanıt | `tid`, `reason` |
| `file_end` | gönderen | `tid`, `sha256` |
| `file_done` | alan | `tid`, `ok`, `error` |
| `notification` | T→B | `key`, `app`, `title`, `text`, `category`, `can_reply` |
| `notification_removed` | T→B | `key` |
| `notification_reply` | B→T | `key`, `text` |
| `input_move` | T→B | `dx`, `dy` |
| `input_button` | T→B | `button` (left/right/middle), `action` (click/down/up) |
| `input_scroll` | T→B | `dy` |
| `input_text` | T→B | `text` |
| `input_key` | T→B | `key` (enter, backspace, tab, esc, left, right, up, down, f5, b) |
| `media_get` | T→B | |
| `media` | T→B | `action` (play_pause, next, previous, set_volume), `value` |
| `media_state` | B→T | `title`, `artist`, `status`, `volume` |
| `error` | iki yön | `message` |

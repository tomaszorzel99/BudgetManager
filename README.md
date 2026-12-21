# BudgetManager

Aplikacja do prowadzenia domowego budżetu: konta, wydatki i przychody, przelewy (także między walutami),
wspólne finanse w grupach, budżety miesięczne, płatności cykliczne, cele oszczędnościowe, kredyty
z harmonogramem spłat, nieruchomości, raporty i eksport do Excela.

Backend napisany w **Java 21 + Spring Boot 3.5**, baza **MySQL 8** z migracjami **Flyway**,
logowanie przez **JWT**. Interfejs to jedna strona HTML (`src/main/resources/static/indexClaude.html`),
serwowana przez tę samą aplikację pod `http://localhost:8080`.

> Szczegółowy opis każdej klasy, metody i przepływu jest w pliku **[DOKUMENTACJA.md](DOKUMENTACJA.md)**.

---

## Spis treści

1. [Funkcje](#funkcje)
2. [Technologie](#technologie)
3. [Architektura](#architektura)
4. [Struktura projektu](#struktura-projektu)
5. [Uruchomienie: Docker (zalecane)](#uruchomienie-docker-zalecane)
6. [Uruchomienie: IntelliJ / Maven (programowanie)](#uruchomienie-intellij--maven-programowanie)
7. [Konfiguracja i profile](#konfiguracja-i-profile)
8. [Baza danych i migracje Flyway](#baza-danych-i-migracje-flyway)
9. [API: lista endpointów](#api-lista-endpointów)
10. [Bezpieczeństwo](#bezpieczeństwo)
11. [Testy](#testy)
12. [Kopie zapasowe](#kopie-zapasowe)
13. [Rozwiązywanie problemów](#rozwiązywanie-problemów)

---

## Funkcje

| Obszar | Co potrafi |
|---|---|
| **Użytkownicy** | Rejestracja, logowanie (JWT), wylogowanie unieważniające wszystkie tokeny, zmiana imienia, e-maila i hasła (z potwierdzeniem obecnym hasłem), usunięcie konta z pseudonimizacją danych. Blokada po 5 nieudanych logowaniach na e-mail lub 20 na adres IP (15 minut). |
| **Grupy (wspólne finanse)** | Każde konto należy do grupy. Grupa ma właściciela, który zaprasza innych tokenem ważnym 1 dzień. Członkowie widzą wspólne konta, transakcje i przelewy. Nowa grupa dostaje 8 domyślnych kategorii. |
| **Konta** | Typy: gotówka, konto bieżące, oszczędnościowe, inwestycyjne, kredyt, nieruchomość. Saldo początkowe z datą, waluta (kod 3-literowy), flaga „dostępne do wydania”, archiwizacja (tylko przy saldzie 0), przywracanie, usuwanie (tylko bez historii), historia konta z saldem po każdej operacji. |
| **Transakcje** | Przychód, wydatek, korekta. Kategoria wymagana, podkategoria opcjonalna. Filtrowanie, wyszukiwanie po tekście, stronicowanie z sumami w każdej walucie. Edytować i usuwać może autor albo właściciel grupy. |
| **Przelewy** | Między własnymi kontami, także w różnych walutach (kurs wymiany, kwota otrzymana liczona automatycznie). Blokada ujemnego salda. |
| **Kategorie** | Kategorie i podkategorie należą do grupy, kolor w formacie `#RRGGBB`. Kategorie systemowe (saldo początkowe, korekty, koszty kredytów) są wspólne i nie da się ich zmienić. |
| **Budżety** | Miesięczny limit na kategorię wydatków w danej walucie. Status `OK` / `WARNING` (od 80%) / `EXCEEDED`. |
| **Płatności cykliczne** | Co tydzień, co 2 tygodnie, co miesiąc, co kwartał, co rok. Ręczne zaksięgowanie, pominięcie albo automatyczne księgowanie (codziennie o 6:15 i przy starcie aplikacji). Lista nadchodzących płatności. |
| **Cele oszczędnościowe** | Kwota docelowa, termin, ile odkładać miesięcznie. Postęp liczony z salda powiązanego konta albo z ręcznych wpłat. |
| **Kredyty** | Rata równa lub malejąca, stała lub zmienna stopa, dopłaty do odsetek, nadpłaty (skrócenie okresu albo niższa rata), wypłaty transz. Podpowiedź raty (kapitał + odsetki dzienne), uzgodnienie z wyciągiem banku. |
| **Nieruchomości** | Konto typu nieruchomość z wyceną aktualizowaną ręcznie. Liczy się do majątku netto, ale nie do „płynnego” majątku. |
| **Raporty** | Miesięczny (przychody, wydatki, oszczędności, koszty kredytów, zbudowany majątek), narastający (salda, aktywa, zobowiązania, majątek netto), historia sald do 36 miesięcy wstecz. |
| **Eksport** | CSV (separator `;`, polskie znaki dla Excela) albo XLSX z trzema arkuszami: Transakcje, Podsumowanie, Przelewy. |

## Technologie

| Warstwa | Biblioteka / narzędzie |
|---|---|
| Język | Java 21 |
| Framework | Spring Boot 3.5.7 (Web, Data JPA, Validation, Security) |
| Baza danych | MySQL 8 (sterownik `mysql-connector-j`), Hibernate jako ORM |
| Migracje | Flyway (`flyway-core`, `flyway-mysql`) |
| Uwierzytelnianie | JWT (`io.jsonwebtoken:jjwt` 0.11.5), BCrypt (siła 12) |
| Dokumentacja API | springdoc-openapi 2.8 (Swagger UI, tylko w profilu `dev`) |
| Kod pomocniczy | Lombok (`@Getter`, `@Setter`, `@Data`, `@Builder`) |
| Frontend | Jeden plik HTML + JavaScript, wykresy Chart.js 4.4 (z CDN) |
| Uruchomienie | Docker + Docker Compose (aplikacja + MySQL 8.4) |
| Testy | JUnit 5, Mockito, Spring Security Test |

## Architektura

Klasyczna architektura warstwowa Spring Boot:

```
 Przeglądarka (index.html)
        │  HTTP + nagłówek  Authorization: Bearer <JWT>
        ▼
 ┌──────────────────────────────────────────────────────────────┐
 │ Spring Security                                              │
 │   JwtAuthorizationFilter → JwtTokenProvider (podpis, wersja) │
 │   JwtAuthenticationEntryPoint (401)                          │
 └──────────────────────────────────────────────────────────────┘
        ▼
 Controller  (REST, walidacja @Valid, @AuthenticationPrincipal)
        ▼
 Service     (logika biznesowa, @Transactional, kontrola dostępu)
        ▼
 Repository  (Spring Data JPA, zapytania JPQL, Specification)
        ▼
 Model       (encje JPA)  ──►  MySQL  (schemat z migracji Flyway)

 Mapper  : encja → DTO (odpowiedź JSON)
 GlobalExceptionHandler : wyjątek → JSON ApiError z kodem HTTP
```

Najważniejsze zasady w kodzie:

- **Saldo konta jest przechowywane** w kolumnie `accounts.balance` i aktualizowane przy każdej transakcji,
  przelewie i spłacie kredytu. Historia sald jest liczona z transakcji i przelewów.
- **Zmiany sald idą przez blokadę wiersza** (`SELECT … FOR UPDATE`, w stałej kolejności id), a encja
  `Account` ma dodatkowo `@Version` (blokada optymistyczna). Dwie równoczesne operacje nie nadpiszą salda.
- **Dostęp do danych przez grupę**: użytkownik widzi konto, jeżeli należy do grupy tego konta.
  Usuwanie, archiwizacja i zaproszenia wymagają bycia **właścicielem** grupy.
- **Kredyt to konto z ujemnym saldem** (dług). Spłata kapitału to przelew na konto kredytu, odsetki
  i opłaty to wydatki w kategorii systemowej „Kredyty i pożyczki”.

## Struktura projektu

```
BudgetManager/
├── pom.xml                       zależności Maven
├── Dockerfile                    budowa obrazu aplikacji (Maven → JRE 21)
├── docker-compose.yml            aplikacja + MySQL 8.4
├── start.command / stop.command  start i stop dwuklikiem (macOS)
├── .env                          hasła i klucz JWT (NIE commitować, jest w .gitignore)
└── src/
    ├── main/java/com/personalfinance/BudgetManager/
    │   ├── BudgetManagerApplication.java   punkt startowy
    │   ├── Audit/            kto i kiedy utworzył / zmienił rekord
    │   ├── Configuration/    Spring Security, JWT, CORS
    │   ├── Controller/       REST API (15 kontrolerów) + Controller/DTO (logowanie)
    │   ├── DTO/              obiekty żądań i odpowiedzi (53 klasy / rekordy)
    │   ├── Exception/        wyjątki i globalna obsługa błędów
    │   ├── Mapper/           konwersja encji na DTO
    │   ├── Model/            encje JPA i enumy
    │   ├── Repositories/     dostęp do bazy (Spring Data JPA)
    │   └── Services/         logika biznesowa
    ├── main/resources/
    │   ├── application.properties          konfiguracja wspólna
    │   ├── application-dev.properties      profil deweloperski
    │   ├── application-prod.properties     profil produkcyjny
    │   ├── db/Migration/V1…V20__*.sql      migracje Flyway
    │   └── static/index.html               cały interfejs użytkownika
    └── test/java/…                         testy JUnit
```

## Uruchomienie: Docker (zalecane)

Ten sposób nie wymaga Javy, Mavena ani MySQL na komputerze. Wystarczy
[Docker Desktop](https://www.docker.com/products/docker-desktop/).

### macOS: dwuklik

1. Jednorazowo nadaj prawo uruchamiania (w terminalu, w katalogu projektu):
   ```bash
   chmod +x start.command stop.command
   ```
2. Zrób dwuklik na **`start.command`**. Skrypt:
   - sprawdza, czy Docker jest zainstalowany, i w razie potrzeby włącza Docker Desktop,
   - przy pierwszym starcie tworzy plik `.env` z losowymi hasłami (`DB_PASSWORD`, `MYSQL_ROOT_PASSWORD`, `JWT_SECRET`),
   - uruchamia `docker compose up -d --build` (pierwszy raz kilka minut, potem kilka sekund),
   - czeka, aż aplikacja odpowie, i otwiera przeglądarkę na `http://localhost:8080`.
3. Zatrzymanie: dwuklik na **`stop.command`** (dane w bazie zostają).

### Windows

Jeżeli w projekcie są pliki `start.bat` / `stop.bat` (z paczki „uruchamianie”), działają tak samo
jak wersje na Maca. Bez nich wpisz w terminalu w katalogu projektu:

```bat
docker compose up -d --build
```

### Ręcznie (każdy system)

```bash
# 1. Plik .env w katalogu projektu (przykład, hasła wymyśl własne):
DB_PASSWORD=dlugie-losowe-haslo
MYSQL_ROOT_PASSWORD=inne-dlugie-haslo
JWT_SECRET=co-najmniej-32-znaki-losowego-tekstu-0123456789abcdef
JWT_EXPIRATION=86400000
APP_PORT=8080

# 2. Start
docker compose up -d --build

# 3. Logi aplikacji
docker compose logs -f app

# 4. Stop (dane zostają) / usunięcie kontenerów razem z danymi
docker compose stop
docker compose down -v      # UWAGA: -v kasuje bazę
```

### Co robi docker-compose.yml

| Usługa | Opis |
|---|---|
| `db` | MySQL 8.4, baza `BudgetManager`, użytkownik `budget`. Dane w wolumenie `db-data`. Port **nie** jest wystawiony na zewnątrz, więc nie koliduje z lokalnym MySQL. Opcja `--lower-case-table-names=1` jest potrzebna, bo migracje V1–V12 piszą nazwę bazy raz jako `BudgetManager`, raz jako `budgetmanager`. |
| `app` | Obraz budowany z `Dockerfile` (etap 1: Maven + JDK 21 buduje JAR, etap 2: sam JRE 21). Startuje dopiero, gdy baza przejdzie healthcheck. JVM działa w strefie `Europe/Warsaw`, żeby płatności cykliczne liczyły dni po polsku. Port `APP_PORT` (domyślnie 8080). |

Wejście z telefonu w tej samej sieci Wi-Fi: `http://ADRES-IP-KOMPUTERA:8080`.

## Uruchomienie: IntelliJ / Maven (programowanie)

Wymagania: JDK 21, MySQL 8 lokalnie (port 3306) z bazą `BudgetManager`.

1. Utwórz bazę:
   ```sql
   CREATE DATABASE BudgetManager CHARACTER SET utf8mb4;
   ```
2. W katalogu projektu utwórz plik `.env` (profil `dev` czyta go automatycznie):
   ```properties
   DB_USERNAME=root
   DB_PASSWORD=twoje-haslo-do-mysql
   JWT_SECRET=co-najmniej-32-znaki-losowego-tekstu-0123456789abcdef
   # opcjonalnie:
   # DB_URL=jdbc:mysql://localhost:3306/BudgetManager?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC
   # CORS_ALLOWED_ORIGINS=http://localhost:5500
   ```
3. Uruchom z profilem `dev`:
   - IntelliJ: *Run → Edit Configurations → Active profiles:* `dev`, uruchom `BudgetManagerApplication`,
   - albo w terminalu:
     ```bash
     ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
     ```
4. Otwórz `http://localhost:8080`. Swagger UI (tylko w `dev`): `http://localhost:8080/swagger-ui.html`.

Flyway przy starcie sam wykona brakujące migracje. Hibernate jest ustawiony na `ddl-auto=validate`,
czyli tylko sprawdza, czy encje pasują do tabel, i nigdy nie zmienia schematu.

Budowa samego pliku JAR: `./mvnw -DskipTests package` → `target/BudgetManager-0.0.1-SNAPSHOT.jar`.

## Konfiguracja i profile

### Zmienne środowiskowe

| Zmienna | Wymagana | Domyślnie | Opis |
|---|---|---|---|
| `DB_URL` | tak (poza `dev`) | `dev`: `jdbc:mysql://localhost:3306/BudgetManager?...` | Adres JDBC bazy |
| `DB_USERNAME` | tak | – | Użytkownik bazy |
| `DB_PASSWORD` | tak | – | Hasło bazy |
| `JWT_SECRET` | tak | – | Klucz podpisu tokenów HS256, **minimum 32 znaki** (krótszy zatrzyma start aplikacji) |
| `JWT_EXPIRATION` | nie | `3600000` (1 h); w `dev` i Dockerze `86400000` (24 h) | Ważność tokenu w milisekundach |
| `CORS_ALLOWED_ORIGINS` | nie | pusto; w `dev`: `http://localhost:5500,http://127.0.0.1:5500` | Lista adresów frontendu z innej domeny, po przecinku. `*` jest zabronione. |
| `LOG_FILE` | nie | brak pliku; w `dev`: `logs/budget-manager.log` | Plik logów |
| `MYSQL_ROOT_PASSWORD` | tylko Docker | – | Hasło roota MySQL w kontenerze |
| `APP_PORT` | tylko Docker | `8080` | Port aplikacji na komputerze |
| `app.recurring.cron` | nie | `0 15 6 * * *` | Kiedy księgować płatności cykliczne (właściwość Springa) |

### Profile

| Plik | Kiedy | Najważniejsze ustawienia |
|---|---|---|
| `application.properties` | zawsze | Dane bazy tylko ze zmiennych, `ddl-auto=validate`, Flyway włączony (`clean` zablokowany), błędy bez szczegółów dla klienta, Swagger wyłączony |
| `application-dev.properties` | `--spring.profiles.active=dev` | Wczytuje `.env`, domyślny `DB_URL` na localhost, Swagger włączony, logi SQL i `DEBUG`, plik logów, komunikaty błędów widoczne |
| `application-prod.properties` | `--spring.profiles.active=prod` | Bez logów SQL, poziom `INFO`/`WARN`, większa pula połączeń (20), obsługa nagłówków proxy (`X-Forwarded-*`). `DB_URL` powinien mieć `sslMode=REQUIRED`. |

Docker Compose nie ustawia profilu, więc w kontenerze działa konfiguracja domyślna z `application.properties`.

## Baza danych i migracje Flyway

Migracje leżą w `src/main/resources/db/Migration` i wykonują się same przy starcie (`baseline-on-migrate=true`).
**Nigdy nie zmieniaj już wykonanej migracji**: Flyway pilnuje sum kontrolnych i aplikacja nie wstanie.
Każda zmiana schematu to nowy plik `V21__opis.sql`, `V22__…` itd. Numeru V6 nie ma (luka jest dozwolona).

| Wersja | Co robi |
|---|---|
| V1 | Schemat początkowy: `users`, `user_group`, `user_user_group`, `categories`, `subcategory`, `accounts`, `transactions`, `transfers`, `groupInvitation` |
| V2 | Kategoria i podkategoria „Initial Balance” |
| V3 | Typ kategorii `INITIAL_BALANCE` |
| V4 | Typ transakcji z liczby na tekst (`INCOME`, `EXPENSE`, …) |
| V5 | Miękkie usuwanie kont (`deleted_at`) |
| V7 | Typ `ADJUSTMENT` i kategoria „Korekta salda” z podkategoriami „Zwrot zakupu”, „Korekta manualna” |
| V8 | Przelewy walutowe: `received_amount`, `exchange_rate` |
| V9 | `users.token_version` (unieważnianie tokenów) |
| V10 | Pseudonimizacja: kolumny audytu przechowują id użytkownika zamiast e-maila, usunięci użytkownicy dostają adres `deleted-<id>@deleted.invalid` |
| V11 | Kolory kategorii w formacie `#RRGGBB`, kolumna wymagana |
| V12 | Tabele `budgets`, `recurring_transactions`, `savings_goals` |
| V13 | Podkategoria w transakcji i płatności cyklicznej staje się opcjonalna |
| V14 | Tabela `loans`, typ konta jako tekst |
| V15 | `system_key` w kategoriach, kategoria „Kredyty i pożyczki” (odsetki, prowizje), dopłaty do odsetek, tabela `loan_payments` |
| V16 | Podkategoria systemowa „Wycena nieruchomości” |
| V17 | `accounts.version` (blokada optymistyczna) |
| V18 | Poprawka typu kategorii salda początkowego |
| V19 | Kategorie i podkategorie przypisane do grup (kopie dla każdej grupy, która ich używała) |
| V20 | Właściciel grupy (`owner_id`), indeksy na datach, `balance` i `account_type` wymagane |

## API: lista endpointów

Wszystkie adresy poza `/api/auth/**` wymagają nagłówka `Authorization: Bearer <token>`.
Błędy zwracane są jako JSON: `{ "timestamp", "status", "error", "message", "path" }`.

### Uwierzytelnianie `/api/auth`
| Metoda | Ścieżka | Opis |
|---|---|---|
| POST | `/api/auth/register` | Rejestracja `{name, email, password}` (hasło 8–64 znaki) → 201 |
| POST | `/api/auth/login` | Logowanie `{email, password}` → `{token}` |
| POST | `/api/auth/logout` | Unieważnia wszystkie tokeny użytkownika → 204 |

### Użytkownik `/api/users`
| Metoda | Ścieżka | Opis |
|---|---|---|
| GET | `/api/users/me` | Dane zalogowanego użytkownika i jego grupy (z członkami) |
| PATCH | `/api/users/me` | Zmiana `name`, `email`, `password` (e-mail i hasło wymagają `currentPassword`) |
| DELETE | `/api/users/me` | Usunięcie konta (pseudonimizacja, przekazanie własności grup) |

### Grupy i zaproszenia
| Metoda | Ścieżka | Opis |
|---|---|---|
| POST | `/api/groups` | Nowa grupa `{groupName}`; twórca zostaje właścicielem |
| POST | `/api/invitations/invite` | Zaproszenie `{groupId, email}` (tylko właściciel) → token ważny 1 dzień |
| POST | `/api/invitations/accept` | Przyjęcie `{token}` (e-mail musi się zgadzać) |

### Konta `/api/accounts`
| Metoda | Ścieżka | Opis |
|---|---|---|
| GET | `/api/accounts` | Aktywne konta ze wszystkich grup użytkownika |
| GET | `/api/accounts/archived` | Konta zarchiwizowane |
| POST | `/api/accounts` | Nowe konto (bez kredytu: kredyt przez `/api/loans`) |
| PATCH | `/api/accounts/{id}` | Zmiana nazwy, typu, waluty, flagi „do wydania” |
| POST | `/api/accounts/{id}/value` | Nowa wycena nieruchomości `{value, date, description}` |
| GET | `/api/accounts/{id}/history` | Historia konta z saldem po każdej operacji |
| PATCH | `/api/accounts/{id}/archive` | Archiwizacja (saldo musi być 0, tylko właściciel grupy) |
| PATCH | `/api/accounts/{id}/unarchive` | Przywrócenie z archiwum |
| DELETE | `/api/accounts/{id}` | Usunięcie (tylko konto bez transakcji i przelewów) |

### Transakcje `/api/transactions`
| Metoda | Ścieżka | Opis |
|---|---|---|
| GET | `/api/transactions` | Lista: `groupId`, `month`, `year`, `categoryType`, `categoryId`, `mine` |
| GET | `/api/transactions/page` | Strona wyników: `page`, `size` (≤200), `from`, `to`, `type`, `categoryId`, `accountId`, `q`, `groupId`, `mine` + sumy w walutach |
| POST | `/api/transactions` | Nowa transakcja `{amount, type, transactionDate, description, accountId, categoryId, subcategoryId}` |
| PATCH | `/api/transactions/{id}` | Zmiana kwoty, opisu, daty, kategorii, podkategorii (`clearSubcategory`) |
| DELETE | `/api/transactions/{id}` | Usunięcie i cofnięcie zmiany salda |

### Przelewy `/api/transfers`
| Metoda | Ścieżka | Opis |
|---|---|---|
| GET | `/api/transfers` | Lista: `accountId`, `month`, `year`, `groupId`, `mine` |
| GET | `/api/transfers/{id}` | Jeden przelew |
| POST | `/api/transfers` | Nowy przelew `{fromAccountId, toAccountId, amount, exchangeRate?, description, transferDate}` |
| PATCH | `/api/transfers/{id}` | Zmiana przelewu (salda przeliczane w jednym kroku) |
| DELETE | `/api/transfers/{id}` | Usunięcie i cofnięcie sald |

### Kategorie i podkategorie
| Metoda | Ścieżka | Opis |
|---|---|---|
| GET | `/api/categories` | Kategorie systemowe + kategorie grup użytkownika |
| POST | `/api/categories` | Nowa kategoria `{name, description, color, type, groupId}` |
| PATCH | `/api/categories/{id}` | Zmiana (typ tylko, gdy kategoria nie jest używana) |
| DELETE | `/api/categories/{id}` | Usunięcie (tylko nieużywanej) |
| GET | `/api/subcategories` | Podkategorie widoczne dla użytkownika |
| POST | `/api/subcategories` | Nowa podkategoria `{name, description, categoryId, groupId}` |
| PATCH | `/api/subcategories/{id}` | Zmiana nazwy, opisu albo przeniesienie do innej kategorii (razem z transakcjami) |
| DELETE | `/api/subcategories/{id}` | Usunięcie |

### Budżety, płatności cykliczne, cele
| Metoda | Ścieżka | Opis |
|---|---|---|
| GET | `/api/budgets?month=&year=` | Budżety z wydaną kwotą i statusem |
| POST | `/api/budgets` | Nowy budżet `{categoryId, amount, currency}` |
| PATCH / DELETE | `/api/budgets/{id}` | Zmiana kwoty / usunięcie |
| GET | `/api/recurring` | Płatności cykliczne użytkownika |
| GET | `/api/recurring/upcoming?from=&to=` | Nadchodzące terminy (domyślnie 60 dni, maks. 400) |
| POST | `/api/recurring` | Nowa płatność cykliczna |
| PATCH / DELETE | `/api/recurring/{id}` | Zmiana / usunięcie |
| POST | `/api/recurring/{id}/post` | Zaksięguj najbliższy termin (opcjonalnie inna kwota lub data) |
| POST | `/api/recurring/{id}/skip` | Pomiń najbliższy termin |
| GET | `/api/goals` | Cele oszczędnościowe |
| POST | `/api/goals` | Nowy cel |
| PATCH / DELETE | `/api/goals/{id}` | Zmiana / usunięcie |
| POST | `/api/goals/{id}/contribute` | Wpłata lub wypłata (kwota ujemna) dla celu bez konta |

### Kredyty `/api/loans`
| Metoda | Ścieżka | Opis |
|---|---|---|
| GET | `/api/loans` | Kredyty użytkownika z podsumowaniem spłat |
| GET | `/api/loans/{id}` | Jeden kredyt |
| POST | `/api/loans` | Nowy kredyt (tworzy konto typu `LOAN` z saldem ujemnym) |
| PATCH | `/api/loans/{id}` | Zmiana parametrów (oprocentowanie, dzień raty, dopłata itd.) |
| GET | `/api/loans/{id}/payments?from=&to=` | Spłaty z długiem po każdej z nich |
| GET | `/api/loans/{id}/payments/suggest?kind=&date=` | Podpowiedź kwot raty / nadpłaty |
| POST | `/api/loans/{id}/payments` | Zapis spłaty, nadpłaty albo wypłaty transzy |
| PUT | `/api/loans/{id}/payments/{paymentId}` | Zmiana spłaty |
| DELETE | `/api/loans/{id}/payments/{paymentId}` | Usunięcie spłaty |
| POST | `/api/loans/{id}/reconcile` | Wyrównanie długu do kwoty z wyciągu banku |

### Raporty i eksport
| Metoda | Ścieżka | Opis |
|---|---|---|
| GET | `/api/report/monthly?month=&year=&groupId=` | Raport miesięczny |
| GET | `/api/report/cumulative?month=&year=&groupId=` | Raport narastający (salda, majątek) |
| GET | `/api/report/comprehensive?month=&year=&groupId=` | Oba powyższe naraz |
| GET | `/api/report/balance-history?month=&year=&months=12&groupId=` | Salda na koniec kolejnych miesięcy (1–36) |
| GET | `/api/export/transactions?format=xlsx\|csv&from=&to=&groupId=` | Plik do pobrania |

## Bezpieczeństwo

- Hasła hashowane **BCrypt** (siła 12), nigdy nie wracają w odpowiedziach.
- **JWT** (HS256) zawiera e-mail i numer wersji tokenu. Wylogowanie, zmiana hasła i zmiana e-maila
  podbijają `users.token_version`, więc wszystkie stare tokeny przestają działać od razu.
- Sesja bezstanowa (`STATELESS`), CSRF wyłączony (token jest w nagłówku, nie w ciasteczku).
- **Limit logowań**: 5 błędów na e-mail albo 20 na IP w ciągu 15 minut daje `429 Too Many Requests`.
- **CORS** tylko dla adresów z `CORS_ALLOWED_ORIGINS`; gdy frontend jest serwowany przez aplikację, CORS nie jest potrzebny.
- Każda operacja w serwisach sprawdza, czy użytkownik należy do grupy danego konta, kategorii lub kredytu.
- Błędy nie ujawniają stack trace ani nazw klas (`server.error.include-*=never`, globalny handler).
- Sekrety tylko w zmiennych środowiskowych i pliku `.env` (w `.gitignore`).

## Testy

```bash
./mvnw test
```

| Klasa | Co sprawdza |
|---|---|
| `AuthServiceTest` | Rejestracja: zapis użytkownika, błąd przy zajętym e-mailu (Mockito) |
| `AuthControllerTest` | `POST /api/auth/register` zwraca 201 (MockMvc) |
| `TransactionServiceTest` | Brak dostępu do konta innej grupy, zmiana salda przy wydatku, przywrócenie salda po usunięciu |
| `BudgetManagerApplicationTests` | Start kontekstu Springa (wymaga działającej bazy i zmiennych `DB_*`, `JWT_SECRET`) |

## Kopie zapasowe

Wersja w Dockerze:

```bash
# kopia
docker compose exec db sh -c 'mysqldump -u root -p"$MYSQL_ROOT_PASSWORD" BudgetManager' > kopia.sql

# przywrócenie
docker compose exec -T db sh -c 'mysql -u root -p"$MYSQL_ROOT_PASSWORD" BudgetManager' < kopia.sql
```

## Rozwiązywanie problemów

| Objaw | Przyczyna i rozwiązanie |
|---|---|
| `required variable MYSQL_ROOT_PASSWORD is missing` | Plik `.env` istnieje (np. z IntelliJ), ale nie ma w nim haseł dla Dockera. Dopisz `MYSQL_ROOT_PASSWORD=…` (i `DB_PASSWORD`, `JWT_SECRET`, jeśli brakuje). |
| `input/output error` przy budowie obrazu | Dysk Dockera jest pełny albo uszkodzony. `docker builder prune -af`, restart Docker Desktop, w ostateczności *Troubleshoot → Reset to factory defaults*. |
| `Failed to open the referenced table` przy migracji V1 | MySQL rozróżnia wielkość liter w nazwach. Uruchom go z `--lower-case-table-names=1` (w `docker-compose.yml` jest to ustawione). |
| `Validate failed: Migrations have failed validation` | Zmieniono już wykonaną migrację. Przywróć jej oryginalną treść, a zmianę przenieś do nowej wersji. |
| `WeakKeyException` przy starcie | `JWT_SECRET` ma mniej niż 32 znaki. |
| Aplikacja nie startuje: `Could not resolve placeholder 'DB_URL'` | Brak zmiennych środowiskowych. Uruchom z profilem `dev` (czyta `.env`) albo ustaw zmienne. |
| `401` na każdym żądaniu | Token wygasł albo został unieważniony (wylogowanie, zmiana hasła). Zaloguj się ponownie. |

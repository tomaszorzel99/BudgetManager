# BudgetManager — dokumentacja kodu

**Objaśnienie działania aplikacji: pakiety, klasy, metody, pola i przepływy**

Stan kodu: listopad 2026 (migracje do V20, 168 plików Java, ok. 8 400 linii kodu backendu
i 2 700 linii frontendu w `index.html`).

---

## Spis treści

1. Jak czytać ten dokument
2. Architektura w pigułce
3. Słownik pojęć domenowych
4. Konfiguracja aplikacji (pom.xml, properties, Docker)
5. Pakiet `Audit`
6. Pakiet `Configuration` (Spring Security, JWT, CORS)
7. Pakiet `Model` (encje i enumy)
8. Pakiet `Repositories`
9. Pakiet `Services`
10. Pakiet `Mapper`
11. Pakiet `DTO`
12. Pakiet `Controller`
13. Pakiet `Exception`
14. Najważniejsze przepływy krok po kroku
15. Baza danych
16. Frontend (`index.html`)
17. Testy
18. Uwagi o jakości kodu (code review)

---

## 1. Jak czytać ten dokument

Dokument idzie od ogółu do szczegółu. Rozdziały 2–4 wyjaśniają, jak aplikacja jest zbudowana
i uruchamiana. Rozdziały 5–13 opisują każdy pakiet: po co jest, jakie ma klasy, jakie pola
i metody mają te klasy i co dokładnie robi każda metoda. Rozdział 14 pokazuje, jak te klasy
współpracują przy typowych operacjach (logowanie, transakcja, przelew, spłata kredytu…).
Rozdział 18 to uwagi z przeglądu kodu: co jest zrobione dobrze i co warto poprawić.

Konwencje:

- `NazwaKlasy.metoda()` oznacza metodę w danej klasie.
- „Encja” to klasa z adnotacją `@Entity`, czyli wiersz w tabeli bazy.
- „DTO” (*Data Transfer Object*) to obiekt, który przychodzi w żądaniu albo wychodzi w odpowiedzi JSON.
- „Grupa” to `UserGroup`, czyli zbiór użytkowników dzielących konta (np. rodzina).
- Kwoty są zawsze typu `BigDecimal` (nigdy `double`), z dokładnością do 2 miejsc po przecinku.

## 2. Architektura w pigułce

Aplikacja to klasyczny backend Spring Boot w architekturze warstwowej. Każde żądanie HTTP przechodzi
przez te same warstwy:

```
żądanie HTTP
   │
   ▼
[1] Filtry Spring Security
    JwtAuthorizationFilter czyta nagłówek "Authorization: Bearer <token>",
    JwtTokenProvider sprawdza podpis, ważność i wersję tokenu,
    ustawia zalogowanego użytkownika w SecurityContext.
   │
   ▼
[2] Controller (@RestController)
    mapuje URL na metodę, waliduje ciało żądania (@Valid),
    pobiera zalogowanego użytkownika (@AuthenticationPrincipal),
    woła serwis, zamienia wynik na DTO (Mapper) i zwraca ResponseEntity.
   │
   ▼
[3] Service (@Service, @Transactional)
    cała logika biznesowa: sprawdza uprawnienia (czy użytkownik należy do grupy),
    reguły (np. nie można zejść poniżej zera przelewem), zmienia salda,
    tworzy i zapisuje encje.
   │
   ▼
[4] Repository (interfejsy Spring Data JPA)
    zapytania do bazy: metody pochodne (findByEmail), JPQL (@Query),
    zapytania dynamiczne (Specification), blokady wierszy.
   │
   ▼
[5] Model (encje JPA) ⇄ MySQL
    schemat tabel tworzą wyłącznie migracje Flyway,
    Hibernate tylko sprawdza zgodność (ddl-auto=validate).

Gdy w dowolnym miejscu poleci wyjątek → GlobalExceptionHandler zamienia go
na odpowiedź JSON ApiError z właściwym kodem HTTP (400/401/403/404/409/422/429/500).
```

Pakiety w `com.personalfinance.BudgetManager`:

| Pakiet | Liczba klas | Rola |
|---|---|---|
| `Audit` | 3 | Automatyczne pola „kto/kiedy utworzył i zmienił” |
| `Configuration` | 4 | Spring Security, JWT, CORS, Swagger |
| `Controller` (+ `Controller/DTO`) | 15 + 3 | REST API |
| `DTO` | 53 | Obiekty żądań i odpowiedzi |
| `Exception` | 16 | Wyjątki domenowe i globalna obsługa błędów |
| `Mapper` | 6 | Encja → DTO |
| `Model` | 21 | Encje JPA i enumy |
| `Repositories` | 17 | Dostęp do bazy |
| `Services` | 25 | Logika biznesowa |

Klasa startowa `BudgetManagerApplication` ma tylko metodę `main`, która wywołuje
`SpringApplication.run(...)`. Adnotacja `@SpringBootApplication` włącza automatyczną konfigurację
i skanowanie wszystkich podpakietów w poszukiwaniu komponentów (`@Service`, `@RestController` itd.).

## 3. Słownik pojęć domenowych

Zanim przejdziemy do klas, warto znać pojęcia, którymi posługuje się kod.

**Użytkownik (`User`)** — osoba z e-mailem i hasłem. Może należeć do wielu grup.

**Grupa (`UserGroup`)** — „gospodarstwo domowe”. Konta, kategorie i podkategorie należą do grupy,
a nie do pojedynczego użytkownika. Wszyscy członkowie grupy widzą jej konta i operacje.
Grupa ma **właściciela** (`owner`): tylko on może archiwizować i usuwać konta oraz zapraszać.

**Konto (`Account`)** — miejsce, gdzie są pieniądze albo dług. Typ konta (`AccountType`):

| Typ | Znaczenie | Saldo |
|---|---|---|
| `CASH` | gotówka | ≥ 0 |
| `CHECKING` | konto bieżące | ≥ 0 przy przelewach |
| `SAVINGS` | oszczędnościowe (liczone w raportach jako oszczędności) | ≥ 0 |
| `INVESTMENT` | inwestycyjne | ≥ 0 |
| `LOAN` | kredyt — **dług przechowywany jako saldo ujemne** | ≤ 0 |
| `PROPERTY` | nieruchomość — wartość szacunkowa | ≥ 0, nigdy „do wydania” |

**Transakcja (`Transaction`)** — zmiana salda jednego konta. Jej typ to `CategoryType`:

| Typ | Znak wpływu na saldo | Kiedy |
|---|---|---|
| `INCOME` | + | przychód |
| `EXPENSE` | − | wydatek |
| `ADJUSTMENT` | ± (kwota może być ujemna) | korekta, wycena nieruchomości, wyrównanie kredytu |
| `INITIAL_BALANCE` | + | saldo początkowe konta (tworzy system) |
| `LIABILITY_OPENING` | − | początkowy dług kredytu (tworzy system) |

**Przelew (`Transfer`)** — przeniesienie pieniędzy między dwoma kontami. Ma kwotę wysłaną (`amount`),
kwotę otrzymaną (`receivedAmount`) i kurs (`exchangeRate`). Dla tej samej waluty kurs = 1.

**Kategoria / podkategoria** — klasyfikacja transakcji. Kategoria ma typ (przychód/wydatek…) i kolor.
**Kategorie systemowe** mają `systemKey` (np. `INITIAL_BALANCE`, `ADJUSTMENT`, `LOAN_COSTS`), są wspólne
dla wszystkich i nie można ich edytować. Stałe kluczy są w klasie `SystemCategory`.

**Kredyt (`Loan`)** — parametry umowy (kwota, okres, oprocentowanie, dzień raty) dołączone do konta
typu `LOAN`. **Spłata (`LoanPayment`)** to rata, nadpłata albo wypłata transzy; każda spłata tworzy
automatycznie przelew (część kapitałowa) i wydatki (odsetki, opłaty).

**Budżet (`Budget`)** — miesięczny limit wydatków na kategorię w danej walucie.
**Płatność cykliczna (`RecurringTransaction`)** — szablon transakcji powtarzanej co określony czas.
**Cel oszczędnościowy (`SavingsGoal`)** — kwota do uzbierania, opcjonalnie powiązana z kontem.

## 4. Konfiguracja aplikacji

### 4.1. `pom.xml`

Projekt dziedziczy po `spring-boot-starter-parent 3.5.7`, co ustala wersje większości bibliotek.
Kluczowe zależności:

- `spring-boot-starter-web` — serwer Tomcat, REST, JSON (Jackson),
- `spring-boot-starter-data-jpa` — Hibernate i Spring Data,
- `spring-boot-starter-validation` — adnotacje `@NotNull`, `@Size`, `@Pattern`…,
- `spring-boot-starter-security` — uwierzytelnianie i autoryzacja,
- `mysql-connector-j` (runtime) — sterownik MySQL,
- `jjwt-api/impl/jackson 0.11.5` — tworzenie i weryfikacja tokenów JWT,
- `flyway-core` + `flyway-mysql` — migracje schematu,
- `springdoc-openapi-starter-webmvc-ui 2.8.0` — Swagger UI,
- `lombok` — generowanie getterów, setterów, konstruktorów (wyłączony z finalnego JAR-a),
- testowe: `spring-boot-starter-test`, `spring-security-test`.

Wtyczka `maven-compiler-plugin` ma Lomboka jako procesor adnotacji, a `spring-boot-maven-plugin`
buduje wykonywalny „fat JAR”.

### 4.2. Pliki `application*.properties`

`application.properties` (zawsze aktywny):

| Klucz | Wartość | Po co |
|---|---|---|
| `spring.datasource.url/username/password` | `${DB_URL}`, `${DB_USERNAME}`, `${DB_PASSWORD}` | Dane bazy wyłącznie ze zmiennych środowiskowych, bez wartości domyślnych (żaden sekret w repozytorium) |
| `spring.jpa.hibernate.ddl-auto` | `validate` | Hibernate nie zmienia schematu, tylko sprawdza zgodność encji z tabelami |
| `spring.jpa.open-in-view` | `true` | Sesja Hibernate otwarta do końca żądania (mappery mogą doczytywać leniwe relacje) |
| `spring.flyway.*` | `enabled`, `locations=classpath:db/Migration`, `baseline-on-migrate`, `clean-disabled` | Migracje z katalogu `db/Migration`, istniejąca baza dostaje bazową wersję, `clean` (kasowanie wszystkiego) zablokowany |
| `jwt.secret` / `jwt.expiration` | `${JWT_SECRET}` / `${JWT_EXPIRATION:3600000}` | Klucz i czas życia tokenu (domyślnie 1 h) |
| `app.cors.allowed-origins` | `${CORS_ALLOWED_ORIGINS:}` | Lista dozwolonych obcych originów (domyślnie brak) |
| `server.error.include-*` | `never` / `false` | Błędy nie ujawniają stack trace ani komunikatów wewnętrznych |
| `springdoc.*.enabled` | `false` | Swagger wyłączony poza profilem dev |
| `logging.file.name` | `${LOG_FILE:}` | Plik logów tylko na życzenie |

`application-dev.properties` dodaje: `spring.config.import=optional:file:.env[.properties]`
(plik `.env` czytany jak properties), domyślny `DB_URL` na `localhost:3306`, CORS dla Live Servera
(`localhost:5500`), Swagger, logi `DEBUG` i SQL, plik `logs/budget-manager.log`, mniejszą pulę
połączeń (5) i widoczne komunikaty błędów.

`application-prod.properties`: `server.forward-headers-strategy=framework` (poprawny adres IP
klienta za reverse proxy, ważne dla limitu logowań), bez logów SQL, pula 20 połączeń z limitami czasu.

### 4.3. Docker

`Dockerfile` jest dwuetapowy. Etap `build` (obraz `maven:3.9-eclipse-temurin-21`) najpierw kopiuje
sam `pom.xml` i pobiera zależności (`dependency:go-offline`), dzięki czemu przy zmianie samego kodu
Docker używa zapisanej warstwy z bibliotekami. Potem kopiuje `src` i buduje JAR bez testów.
Etap końcowy (`eclipse-temurin:21-jre`) zawiera tylko JRE i `app.jar`, działa jako nieuprzywilejowany
użytkownik `budget`. `JAVA_OPTS` ustawia limit pamięci na 75% kontenera i strefę `Europe/Warsaw`.

`docker-compose.yml` definiuje usługi `db` (MySQL 8.4 z healthcheckiem `mysqladmin ping`) i `app`
(startuje po zdrowej bazie). Zmienne `${DB_PASSWORD:?…}` z dwukropkiem i pytajnikiem powodują,
że Compose przerwie start z czytelnym komunikatem, gdy w `.env` brakuje hasła.

`start.command` (macOS) wykonuje kolejno: sprawdzenie `docker`, uruchomienie Docker Desktop
(`open -a Docker`) i czekanie do 120 s, utworzenie `.env` z `openssl rand` (tylko gdy pliku nie ma),
`docker compose up -d --build`, odpytywanie `http://localhost:PORT/` co 2 s (do 3 minut),
otwarcie przeglądarki. Przy błędzie pokazuje ostatnie 40 linii logów. `stop.command` robi
`docker compose stop`.

## 5. Pakiet `Audit`

Cel: każda ważna encja automatycznie wie, kiedy i przez kogo została utworzona i ostatnio zmieniona.

### `AuditableEntity` (abstrakcyjna, `@MappedSuperclass`)

Klasa bazowa dla encji: `Account`, `Budget`, `Loan`, `LoanPayment`, `RecurringTransaction`,
`SavingsGoal`, `Transaction`, `Transfer`, `User`, `UserGroup`. `@MappedSuperclass` znaczy, że sama nie
ma tabeli, ale jej pola stają się kolumnami w tabelach klas pochodnych. `@EntityListeners(AuditingEntityListener.class)`
podpina mechanizm Spring Data, który wypełnia pola przed zapisem.

| Pole | Adnotacje | Kolumna | Znaczenie |
|---|---|---|---|
| `createdAt` | `@CreatedDate`, `updatable=false` | `created_at` | Data i godzina utworzenia |
| `updatedAt` | `@LastModifiedDate` | `updated_at` | Data ostatniej zmiany |
| `createdBy` | `@CreatedBy`, `updatable=false` | `created_by` | Id użytkownika (jako tekst) albo `SYSTEM` |
| `updatedBy` | `@LastModifiedBy` | `updated_by` | Id ostatnio zmieniającego |

Klasa ma tylko gettery (Lombok `@Getter`), bo pól nie ustawia się ręcznie.

### `JpaAuditingConfig`

Pusta klasa `@Configuration` z `@EnableJpaAuditing`. Włącza cały mechanizm audytu.

### `AuditConfig`

Definiuje bean `auditorProvider` typu `AuditorAware<String>`, czyli funkcję „kto teraz działa?”.
Pobiera `Authentication` z `SecurityContextHolder`; jeżeli użytkownik jest zalogowany i jest
`CustomUserDetails`, zwraca jego **id** (nie e-mail — to celowa pseudonimizacja z migracji V10).
W przeciwnym razie zwraca `"SYSTEM"` (np. przy rejestracji albo gdy płatność cykliczną księguje
harmonogram w tle).

## 6. Pakiet `Configuration`

### 6.1. `SecurityConfig`

Adnotacje: `@Configuration`, `@EnableWebSecurity`, `@EnableMethodSecurity(prePostEnabled = true)`
(umożliwia `@PreAuthorize`, choć obecnie nieużywane), `@EnableConfigurationProperties(CorsProperties.class)`.

Pola (wstrzykiwane konstruktorem): `userDetailsService` (`CustomUserDetailsService`),
`jwtAuthorizationFilter`, `jwtAutheticationEntryPoint` (literówka w nazwie, pole nieużywane, bo
entry point przychodzi też jako parametr metody).

| Metoda (bean) | Co robi |
|---|---|
| `securityFilterChain(HttpSecurity, JwtAuthenticationEntryPoint)` | Główna konfiguracja: włącza CORS (z beana `corsConfigurationSource`), wyłącza CSRF (token w nagłówku, nie w ciasteczku), ustawia entry point dla braku uwierzytelnienia, zezwala bez logowania na `/`, `/index.html`, `/index-stary.html`, `/favicon.ico`, `/api/auth/**` i adresy Swaggera, wszystko inne wymaga uwierzytelnienia. Wstawia `JwtAuthorizationFilter` przed standardowy filtr logowania formularzem i ustawia sesję `STATELESS` (serwer nie pamięta sesji, każde żądanie niesie token). |
| `authenticationProvider()` | `DaoAuthenticationProvider` — sprawdza e-mail i hasło przez `CustomUserDetailsService` i `passwordEncoder()` |
| `passwordEncoder()` | `BCryptPasswordEncoder(12)` — siła 12 (2^12 rund), wolny celowo, utrudnia łamanie haseł |
| `authenticationManager(AuthenticationConfiguration)` | Udostępnia `AuthenticationManager` (używa go `AuthService.login`) |
| `customOpenAPI()` | Opis dla Swaggera: schemat `bearerAuth` (HTTP Bearer JWT), dzięki czemu w Swagger UI jest przycisk „Authorize” |
| `corsConfigurationSource(CorsProperties)` | Reguły CORS dla `/api/**`: originy z konfiguracji, metody GET/POST/PATCH/DELETE/OPTIONS, nagłówki `Authorization` i `Content-Type`, eksponowany `Content-Disposition` (nazwa pobieranego pliku), bez ciasteczek, cache preflight 1 h |

### 6.2. `CorsProperties` (record)

`@ConfigurationProperties("app.cors")` — Spring wypełnia rekord wartością `app.cors.allowed-origins`.
Pole: `List<String> allowedOrigins`. Konstruktor kanoniczny zamienia `null` na pustą listę i
**odrzuca niebezpieczne wartości**: pusty wpis, `*` i `null` — wtedy aplikacja nie wystartuje
(`IllegalStateException` z podpowiedzią). To chroni przed przypadkowym otwarciem API dla każdej strony.

### 6.3. `JwtTokenProvider`

Tworzy i weryfikuje tokeny JWT.

| Pole | Typ | Znaczenie |
|---|---|---|
| `VERSION_CLAIM` | `static final String = "ver"` | Nazwa pola w tokenie z wersją tokenów użytkownika |
| `secretKey` | `SecretKey` | Klucz HMAC zbudowany z `jwt.secret` (`Keys.hmacShaKeyFor` wymaga ≥ 32 bajtów) |
| `expirationMillis` | `long` | Czas życia tokenu; konstruktor odrzuca wartość ≤ 0 |
| `userDetailsService` | `UserDetailsService` | Do wczytania użytkownika z bazy przy weryfikacji |

| Metoda | Działanie |
|---|---|
| `createToken(String email, int tokenVersion)` | Buduje JWT: `sub` = e-mail, `ver` = wersja, `iat` = teraz, `exp` = teraz + ważność, podpis HS256 |
| `getAuthentication(String token)` | Parsuje token, wczytuje użytkownika po e-mailu. Jeżeli konto jest wyłączone → `DisabledException`. Jeżeli `ver` w tokenie ≠ `tokenVersion` w bazie → `CredentialsExpiredException("Token has been revoked")`. Zwraca `UsernamePasswordAuthenticationToken` z `CustomUserDetails` jako *principal* |
| `validateToken(String token)` | `true`, gdy podpis i data ważności są poprawne; łapie `JwtException` i `IllegalArgumentException` |
| `parseClaims(String token)` (prywatna) | `Jwts.parserBuilder().setSigningKey(...).build().parseClaimsJws(token).getBody()` |

Mechanizm **wersji tokenu** jest sednem bezpiecznego wylogowania: JWT nie da się „usunąć” z serwera,
więc zamiast tego w bazie podbija się `users.token_version`. Każdy stary token ma starą wersję
i przy następnym żądaniu zostaje odrzucony.

### 6.4. `JwtAuthorizationFilter`

Dziedziczy po `OncePerRequestFilter` (wykona się dokładnie raz na żądanie).
Metoda `doFilterInternal`:

1. czyta nagłówek `Authorization`,
2. jeśli zaczyna się od `Bearer `, wycina token (`substring(7)`),
3. jeśli `validateToken` zwróci `true`, woła `getAuthentication` i wkłada wynik do `SecurityContextHolder`,
4. jeśli `getAuthentication` rzuci `AuthenticationException` (konto wyłączone, token unieważniony), czyści kontekst,
5. zawsze przekazuje żądanie dalej (`filterChain.doFilter`).

Filtr sam nie zwraca 401. Jeżeli kontekst zostanie pusty, a adres wymaga logowania, Spring Security
wywoła `JwtAuthenticationEntryPoint`, który przekaże błąd do `GlobalExceptionHandler`.



## 7. Pakiet `Model`

Encje używają Lomboka: `@Getter`, `@Setter` (gettery/settery dla wszystkich pól) i `@NoArgsConstructor`
(pusty konstruktor wymagany przez JPA). Identyfikatory to `Long` z `@GeneratedValue(strategy = IDENTITY)`,
czyli `AUTO_INCREMENT` w MySQL. Relacje `@ManyToOne(fetch = LAZY)` znaczą, że powiązany obiekt jest
doczytywany z bazy dopiero przy pierwszym użyciu.

### 7.1. `User` → tabela `users`

| Pole | Typ | Uwagi |
|---|---|---|
| `id` | `Long` | klucz główny |
| `name` | `String` | `@NotBlank` |
| `email` | `String` | `@Email`, `@NotBlank`, unikalny; zapisywany małymi literami (normalizacja w `AuthService`) |
| `password` | `String` | hash BCrypt |
| `enabled` | `boolean` | `false` po usunięciu konta; wyłączony użytkownik nie przejdzie weryfikacji tokenu |
| `tokenVersion` | `int` | wersja tokenów (kolumna `token_version`) |
| `userGroups` | `Set<UserGroup>` | `@ManyToMany` przez tabelę łączącą `user_user_group` (`user_id`, `group_id`); kaskada PERSIST i MERGE |

Metoda `revokeTokens()` zwiększa `tokenVersion` o 1, unieważniając wszystkie wydane tokeny.

### 7.2. `UserGroup` → tabela `user_group`

| Pole | Typ | Uwagi |
|---|---|---|
| `id`, `name` | | nazwa `@NotBlank` |
| `accounts` | `Set<Account>` | `@OneToMany(mappedBy = "group")` — strona odwrotna relacji z `Account` |
| `users` | `Set<User>` | `@ManyToMany(mappedBy = "userGroups")` — strona odwrotna; właścicielem relacji jest `User` |
| `owner` | `User` | `@ManyToOne`, kolumna `owner_id` (dodana w V20) |

`isOwnedBy(Long userId)` — `true`, gdy grupa ma właściciela i jego id równa się podanemu.

### 7.3. `Account` → tabela `accounts`

| Pole | Typ | Uwagi |
|---|---|---|
| `id`, `name` | | |
| `accountType` | `AccountType` | zapisywany jako tekst (`@Enumerated(STRING)`, `VARCHAR(30)`) |
| `currency` | `String` | kod waluty, zapisywany wielkimi literami |
| `balance` | `BigDecimal(38,2)` | **aktualne saldo**; dla kredytu ujemne |
| `availableForSpending` | `Boolean` | czy pieniądze liczą się do „dostępne do wydania” w raportach |
| `group` | `UserGroup` | właściciel konta (wymagany) |
| `deletedAt` | `LocalDateTime` | data archiwizacji; `null` = konto aktywne (tzw. *soft delete*) |
| `version` | `Long` | `@Version` — blokada optymistyczna: przy zapisie Hibernate sprawdza, czy nikt nie zmienił wiersza w międzyczasie |

Metody: `isLiability()` (typ `LOAN`), `isProperty()` (typ `PROPERTY`), `prePersist()` (`@PrePersist`,
obecnie pusta — patrz rozdział 18).

### 7.4. Enumy kont i transakcji

`AccountType`: `CASH, CHECKING, SAVINGS, INVESTMENT, LOAN, PROPERTY`. Metody instancji
`isLiability()` / `isProperty()` i statyczne odpowiedniki przyjmujące `null` (zwracają wtedy `false`).

`CategoryType`: `INCOME, EXPENSE, INITIAL_BALANCE, ADJUSTMENT, LIABILITY_OPENING`.

- `signed(BigDecimal amount)` — zamienia kwotę na zmianę salda: dla `EXPENSE` i `LIABILITY_OPENING`
  zwraca kwotę ze znakiem minus, dla pozostałych bez zmian. To jedno miejsce, które decyduje
  o kierunku wpływu transakcji na saldo; używają go serwisy transakcji, historii i salda historycznego.
- `isOpeningBalance()` — `true` dla `INITIAL_BALANCE` i `LIABILITY_OPENING` (tych transakcji nie można
  tworzyć, edytować ani usuwać ręcznie).

### 7.5. `Transaction` → tabela `transactions`

Indeksy: `idx_user_id`, `idx_transaction_date`, `idx_user_date` (+ `idx_transaction_account_date` z V20).

| Pole | Typ | Uwagi |
|---|---|---|
| `amount` | `BigDecimal` | zawsze dodatnia, poza `ADJUSTMENT`, gdzie może być ujemna |
| `type` | `CategoryType` | |
| `description` | `String` | |
| `transactionDate` | `LocalDate` | data księgowania (wymagana) |
| `user` | `User` | autor transakcji |
| `account` | `Account` | konto, którego saldo zmienia |
| `category` | `Category` | wymagana |
| `subcategory` | `Subcategory` | opcjonalna (od V13) |

Metody:
- `isAmountValid()` z `@AssertTrue` — walidacja Bean Validation przy zapisie: kwota > 0, wyjątkiem jest
  `ADJUSTMENT`, który może mieć kwotę ujemną (np. spadek wyceny nieruchomości),
- `signedAmount()` — `type.signed(amount)`.

### 7.6. `Transfer` → tabela `transfers`

| Pole | Typ | Uwagi |
|---|---|---|
| `fromAccount`, `toAccount` | `Account` | konta źródłowe i docelowe (relacje EAGER — domyślne dla `@ManyToOne`) |
| `amount` | `BigDecimal` | kwota zdjęta z konta źródłowego (w jego walucie) |
| `receivedAmount` | `BigDecimal(38,2)` | kwota dodana na konto docelowe (w jego walucie) |
| `exchangeRate` | `BigDecimal(30,12)` | kurs; `receivedAmount = amount × exchangeRate`, zaokrąglone do groszy |
| `description` | `String` | |
| `transferDate` | `LocalDate` | |
| `user` | `User` | autor |

### 7.7. `Category` → tabela `categories` i `Subcategory` → tabela `subcategory`

`Category`: `name`, `description`, `color` (`#RRGGBB`, 7 znaków), `type` (`CategoryType`),
`systemKey` (unikalny, niezmienny; `null` dla kategorii użytkownika), `group` (`null` dla systemowych).
Ograniczenie unikalności: (`group_id`, `name`, `type`) — w jednej grupie nie ma dwóch kategorii
o tej samej nazwie i typie.

`Subcategory`: `name`, `description`, `category` (wymagana), `systemKey`, `group`.

Obie klasy mają:
- `isSystem()` — `systemKey != null`,
- `isUsableIn(UserGroup accountGroup)` — kategoria systemowa pasuje wszędzie; kategoria użytkownika
  tylko do kont z tej samej grupy. Tę metodę wołają serwisy przed przypisaniem kategorii do transakcji.

### 7.8. `SystemCategory`

Klasa ze stałymi tekstowymi (prywatny konstruktor, nie da się utworzyć obiektu). Klucze kategorii
i podkategorii systemowych, wyszukiwanych w bazie przez `findBySystemKey`:

| Stała | Do czego |
|---|---|
| `INITIAL_BALANCE` | kategoria i podkategoria salda początkowego |
| `ADJUSTMENT` | kategoria „Korekta salda” |
| `ADJUSTMENT_REFUND`, `ADJUSTMENT_MANUAL` | podkategorie „Zwrot zakupu”, „Korekta manualna” |
| `PROPERTY_VALUATION` | podkategoria „Wycena nieruchomości” |
| `LOAN_COSTS` | kategoria „Kredyty i pożyczki” |
| `LOAN_INTEREST`, `LOAN_FEES` | podkategorie „Odsetki”, „Prowizje i opłaty” |

### 7.9. `GroupInvitation` → tabela `groupInvitation`

`token` (unikalny UUID), `email` (adres zaproszonego), `group`, `expiresAt`, `accepted` (`boolean`).

### 7.10. `Budget` → tabela `budgets`

`user`, `category`, `amount` (limit miesięczny), `currency` (3 znaki). Unikalność
(`user_id`, `category_id`, `currency`): jeden budżet na kategorię i walutę dla użytkownika.
Budżet nie ma miesiąca — ten sam limit obowiązuje co miesiąc, a miesiąc wybiera się przy odczycie.

### 7.11. `RecurringTransaction` → tabela `recurring_transactions`

| Pole | Uwagi |
|---|---|
| `user`, `account`, `category`, `subcategory` | właściciel, konto, klasyfikacja (podkategoria opcjonalna od V13) |
| `type` | tylko `INCOME` albo `EXPENSE` (pilnuje serwis) |
| `amount`, `description` | |
| `frequency` | `RecurrenceFrequency` |
| `startDate` | data „kotwicy” — z niej bierze się dzień miesiąca |
| `nextDate` | najbliższy niezaksięgowany termin |
| `endDate` | opcjonalny koniec |
| `autoPost` | czy księgować automatycznie |
| `active` | czy aktywna |

`advance()` przesuwa `nextDate` na kolejny termin (`frequency.next(nextDate, startDate)`); jeżeli
nowy termin wypada po `endDate`, ustawia `active = false`.

### 7.12. `RecurrenceFrequency`

`WEEKLY, BIWEEKLY, MONTHLY, QUARTERLY, YEARLY`.

- `next(LocalDate current, LocalDate start)` — następny termin: +1 tydzień, +2 tygodnie, +1 miesiąc,
  +3 miesiące, +1 rok. Dla miesięcy, kwartałów i lat używa prywatnej `anchored(date, start)`:
  ustawia dzień miesiąca jak w `start`, ale nie dalej niż długość miesiąca. Dzięki temu płatność
  „31-go” wypadnie 28/29 lutego, a w marcu wróci na 31-go (nie „przesunie się” na stałe na 28-go).
- `perMonth()` — ile razy w miesiącu średnio występuje (52/12, 26/12, 1, 1/3, 1/12). Służy do
  wyliczenia `monthlyEstimate`, czyli miesięcznego kosztu płatności.

### 7.13. `SavingsGoal` → tabela `savings_goals`

`user`, `name`, `targetAmount`, `savedAmount` (ręczne wpłaty, domyślnie 0), `currency`,
`targetDate` (opcjonalny termin), `account` (opcjonalne powiązane konto), `color`.

### 7.14. Kredyty: `Loan`, `LoanPayment` i enumy

`Loan` → tabela `loans`:

| Pole | Uwagi |
|---|---|
| `account` | `@OneToOne` do konta typu `LOAN` (unikalne) — tam jest aktualny dług |
| `lender` | nazwa banku/pożyczkodawcy |
| `originalPrincipal` | kwota kredytu z umowy |
| `startDate`, `termMonths` | początek i okres w miesiącach (1–600) |
| `annualInterestRate` | oprocentowanie roczne w procentach, 4 miejsca po przecinku (7.2500 = 7,25%) |
| `rateType` | `LoanRateType`: `FIXED` / `VARIABLE` (informacyjne) |
| `installmentType` | `InstallmentType`: `ANNUITY` (rata równa) / `DECREASING` (malejąca) |
| `paymentDay` | dzień miesiąca płatności raty (1–31) |
| `overpaymentStrategy` | `OverpaymentStrategy`: `SHORTEN_TERM` / `REDUCE_INSTALLMENT` |
| `defaultPaymentAccount` | domyślne konto, z którego płacone są raty |
| `subsidizedRate`, `subsidyEndDate` | oprocentowanie po dopłacie (np. „Bezpieczny kredyt 2%”) i koniec dopłat |

Metody `Loan`:
- `hasSubsidyOn(LocalDate date)` — czy w danym dniu przysługuje dopłata: stopa dopłaty jest ustawiona,
  niższa niż umowna i data nie jest po końcu dopłat,
- `plannedEndDate()` — `startDate + termMonths`,
- `nextPaymentDate(LocalDate from)` — najbliższy dzień raty od daty `from` (z uwzględnieniem krótszych miesięcy),
- `lastDueDateBefore(LocalDate date)` — ostatni termin raty przed datą, ale nie wcześniej niż start kredytu
  (od tej daty liczą się odsetki, gdy nie było jeszcze żadnej spłaty).

`LoanPayment` → tabela `loan_payments`:

| Pole | Uwagi |
|---|---|
| `loan`, `user` | kredyt i autor |
| `kind` | `LoanPaymentKind`: `INSTALLMENT` (rata), `OVERPAYMENT` (nadpłata), `DISBURSEMENT` (wypłata transzy) |
| `paymentDate` | |
| `principalAmount` | część kapitałowa |
| `interestAmount` | odsetki naliczone przez bank (przed dopłatą) |
| `subsidyAmount` | część odsetek zapłacona przez państwo |
| `feeAmount` | prowizje i opłaty |
| `strategy` | tylko dla nadpłaty |
| `payerAccount` | konto, z którego zapłacono (albo na które wpłynęła transza) |
| `transfer` | powiązany przelew kapitału (płatnik → kredyt albo kredyt → płatnik) |
| `interestTransaction`, `feeTransaction` | powiązane wydatki odsetek i opłat |
| `description` | |

Metody `LoanPayment`:
- `interestPaid()` — `interestAmount − subsidyAmount` (to, co faktycznie zapłacił kredytobiorca),
- `payerAmount()` — ile zeszło z konta płatnika: przy spłacie kapitał + zapłacone odsetki + opłaty;
  przy wypłacie transzy kwota netto, która wpłynęła (kapitał − opłata).

`LoanPaymentKind.isRepayment()` — `true` dla raty i nadpłaty, `false` dla wypłaty.



## 8. Pakiet `Repositories`

Repozytoria to interfejsy dziedziczące po `JpaRepository<Encja, Long>`. Spring Data generuje ich
implementację w czasie startu. Daje to od razu metody `save`, `findById`, `findAll`, `delete`, `count`…
Dodatkowe metody powstają na trzy sposoby:

1. **Metody pochodne** — nazwa metody to zapytanie, np. `findByEmail(String)` → `WHERE email = ?`,
   `existsByAccountIdAndTypeNotIn(id, types)` → `SELECT 1 … WHERE account_id = ? AND type NOT IN (…)`.
2. **`@Query` z JPQL** — zapytanie na encjach (nie tabelach). `JOIN FETCH` doczytuje relacje jednym
   zapytaniem (unika problemu N+1). `COALESCE(SUM(...), 0)` zwraca 0 zamiast `null`, gdy nie ma wierszy.
3. **Własna implementacja** — interfejs `XxxRepository` + klasa `XxxRepositoryImpl` (Spring sam ją
   znajduje po przyrostku `Impl`), gdy potrzebny jest `EntityManager` lub Criteria API.

### 8.1. `UserRepository`
`findByEmail(String)` → `Optional<User>`; `existsByEmail(String)`.

### 8.2. `UserGroupRepository`
Tylko metody standardowe.

### 8.3. `AccountRepository` (+ `AccountLockingRepository`)

| Metoda | Co zwraca |
|---|---|
| `findActiveByGroupIn(Set<UserGroup>)` | Aktywne konta z podanych grup, z doczytaną grupą i jej użytkownikami (`JOIN FETCH`) |
| `findArchivedByGroupIn(Set<UserGroup>)` | Konta zarchiwizowane (`deletedAt IS NOT NULL`) |
| `findByIdAndGroupUsersId(Long id, Long userId)` | Konto, jeżeli użytkownik należy do jego grupy — podstawowy test dostępu |
| `getTotalAvailableBalance(groupIds)` | Suma sald kont „do wydania”, bez kredytów i zarchiwizowanych |
| `getTotalBalanceByType(groupIds, type)` | Suma sald kont danego typu |
| `getTotalBalance(groupIds)` | Suma wszystkich aktywnych sald (kredyty ujemne, więc to majątek netto) |
| `findForHistoricalReport(groupIds)` | Wszystkie konta grup, także zarchiwizowane |
| `findByIdWithLock(Long id)` | z `AccountLockingRepository`, patrz niżej |

`AccountLockingRepositoryImpl.findByIdWithLock(id)`: `entityManager.find` → `flush()` (zapisuje
oczekujące zmiany) → `refresh(account, PESSIMISTIC_WRITE)`. `refresh` z blokadą wykonuje
`SELECT … FOR UPDATE`, więc inne transakcje chcące zmienić to samo konto czekają, aż bieżąca się
zakończy, a obiekt w pamięci ma świeże saldo z bazy. To fundament poprawności sald przy
równoczesnych operacjach.

### 8.4. `TransactionRepository` (+ `JpaSpecificationExecutor`, `TransactionTotalsRepository`)

| Metoda | Do czego |
|---|---|
| `existsByAccountIdAndTypeNotIn(id, types)` | Czy konto ma „prawdziwe” transakcje (np. poza saldem początkowym) — blokada usuwania konta |
| `existsByAccountId(id)`, `deleteByAccountId(id)`, `existsByCategoryId(id)` | Sprawdzenia i sprzątanie |
| `moveSubcategoryToCategory(subId, category)` | `UPDATE` przenoszący transakcje podkategorii do nowej kategorii (`flushAutomatically` zapisuje najpierw zmiany w pamięci) |
| `isPartOfLoanPayment(transactionId)` | Czy transakcja to odsetki/opłata spłaty kredytu (wtedy nie wolno jej edytować osobno) |
| `findAll(Specification, Sort)` i `findAll(Specification, Pageable)` | Nadpisane z `@EntityGraph(category, subcategory, account, user)` — dynamiczne filtrowanie z doczytaniem relacji jednym zapytaniem |
| `getTotalExpensesBySystemCategory(groupIds, systemKey, start, end)` | Suma wydatków w kategorii systemowej (koszty kredytów) |
| `sumByTypeBetween(groupIds, type, start, end)` | Suma kwot danego typu w okresie |
| `sumByTypeUntil(groupIds, type, end)` | Suma narastająco do daty |
| `findForHistoricalReport(accountIds, endDate)` | Transakcje kont do daty (salda historyczne) |
| `findLiabilityOpenings(accountIds)` | Transakcje otwarcia długu (do szacowania długu wstecz) |
| `sumExpensesByCategory(groupIds, currency, start, end)` | Wydatki pogrupowane po kategorii w walucie (budżety) |
| `findAllForAccountHistory(accountId)` | Wszystkie transakcje konta z autorem i kategoriami |

`TransactionTotalsRepositoryImpl.totalsByCurrency(Specification)` buduje zapytanie Criteria API:
`SELECT account.currency, type, SUM(amount) … WHERE <ten sam filtr co lista> GROUP BY currency, type`.
Wynik składa w mapę waluta → [przychody, wydatki] (`TreeMap`, więc waluty są posortowane) i zwraca
listę `CurrencyTotalsDTO`. Dzięki temu strona transakcji pokazuje sumy dla całego filtra, a nie tylko
bieżącej strony.

### 8.5. `TransferRepository`

| Metoda | Do czego |
|---|---|
| `existsByFromAccountIdOrToAccountId` | Czy konto ma przelewy |
| `findByIdWithLock(id)` | `@Lock(PESSIMISTIC_WRITE)` — blokada przelewu przy edycji/usuwaniu |
| `findVisible(groupIds, userId, accountId, start, end)` | Przelewy, w których jedno z kont należy do grup; opcjonalne filtry (parametr `null` = brak filtra dzięki `:x IS NULL OR …`) |
| `findByUserAndDateBetween`, `findByUserId` | Przelewy autora (eksport) |
| `getTotalTransfersToTypeByMonth` / `FromTypeByMonth` | Wpłaty na / wypłaty z kont danego typu (np. `SAVINGS`) w miesiącu |
| `getCumulativeTransfersToType` / `FromType` | To samo narastająco do daty |
| `findForHistoricalReport(accountIds, end)` | Przelewy kont do daty |
| `findAllForAccountHistory(accountId)` | Przelewy konta do historii |

### 8.6. `CategoryRepository`, `SubcategoryRepository`

`findBySystemKey(key)`; `findVisible(groupIds)` — kategorie systemowe **lub** należące do grup
użytkownika, posortowane po nazwie (podkategorie z doczytaną kategorią);
`existsByGroupIdAndNameAndType(…)` i `…AndIdNot(…)` — kontrola duplikatów przy tworzeniu i edycji.

### 8.7. `BudgetRepository`

`findAllForUser(userId)` (z kategorią), `findByIdAndUserId`, `existsByUserIdAndCategoryIdAndCurrency`,
`existsByCategoryId`.

### 8.8. `RecurringTransactionRepository`

`findAllForUser(userId)` — posortowane: aktywne najpierw, potem po najbliższym terminie;
`findByIdAndUserId`; `findDueForAutoPost(date)` — aktywne z `autoPost = true` i `nextDate ≤ date`;
`existsByAccountId`, `existsByCategoryId`; `moveSubcategoryToCategory`; `deleteAllForAccount`,
`deactivateAllForAccount`.

### 8.9. `SavingsGoalRepository`

`findAllForUser(userId)` (z kontem, po dacie utworzenia), `findByIdAndUserId`,
`unlinkAccount(accountId)` — odłącza konto od celów przed jego usunięciem.

### 8.10. `InvitationRepository`

`findByToken(String)`.

### 8.11. `LoanRepository`

`findActiveForUser(userId)` — kredyty z aktywnych kont w grupach użytkownika; `findByIdForUser(id, userId)`
— test dostępu; `findByAccountIds`; `hasPayments(accountId)` — czy konto było płatnikiem lub kredytem
w jakiejkolwiek spłacie; `deleteByAccountId`; `unlinkPaymentAccount`.

### 8.12. `LoanPaymentRepository`

| Metoda | Do czego |
|---|---|
| `findForLoan(loanId, from, to)` | Spłaty kredytu od najnowszej, z kontem płatnika |
| `findByIdAndLoanId` | Spłata należąca do tego kredytu |
| `findRepaymentsBefore(loanId, before)` | Raty i nadpłaty przed datą, od najnowszej (do liczenia odsetek od ostatniej spłaty) |
| `sumPrincipal(groupIds, kind, start, end)` | Suma kapitału danego rodzaju w okresie (raporty) |
| `sumSubsidy(groupIds, start, end)` | Suma dopłat |
| `totalsForLoan(loanId)` | Jedno zapytanie zwracające rekord `Totals`: kapitał z rat, nadpłaty, wypłaty, odsetki, dopłaty, opłaty, liczba spłat, data ostatniej spłaty i ostatniej raty |

`Totals` to rekord zagnieżdżony w interfejsie, tworzony bezpośrednio w JPQL (`SELECT new …Totals(...)`),
ze stałą `EMPTY` dla nowego kredytu.

## 9. Pakiet `Services`

Serwisy to klasy `@Service`. Zależności dostają przez konstruktor (wstrzykiwanie przez konstruktor,
pola `final`). Metody zmieniające dane mają `@Transactional` — wszystko w środku wykona się w jednej
transakcji bazy: albo całość, albo nic (przy wyjątku `RuntimeException` następuje *rollback*).
Metody tylko czytające mają `@Transactional(readOnly = true)`.

Wspólny wzorzec kontroli dostępu: serwis wczytuje zasób i sprawdza, czy zalogowany użytkownik
należy do grupy, do której zasób należy. Gdy nie — rzuca `AccessDeniedException` (403) albo
wyjątek „nie znaleziono” (404), żeby nie zdradzać, że zasób istnieje.

### 9.1. `CustomUserDetailsService`

Implementuje `UserDetailsService` — interfejs, którego Spring Security używa do wczytania użytkownika.
`loadUserByUsername(String email)` szuka po e-mailu i zwraca `CustomUserDetails` (id, e-mail, hash
hasła, brak ról, `enabled`, `tokenVersion`). Gdy brak — `UsernameNotFoundException`.

### 9.2. `AuthService`

Stałe: `MAX_FAILURES_PER_EMAIL = 5`, `MAX_FAILURES_PER_IP = 20`.
Zależności: `UserRepository`, `PasswordEncoder`, `AuthenticationManager`, `JwtTokenProvider`, `LoginAttemptService`.

| Metoda | Działanie |
|---|---|
| `normalizeEmail(String)` (statyczna) | `trim()` + małe litery — e-maile porównywane bez względu na wielkość liter |
| `register(RegisterRequest)` | Normalizuje e-mail; gdy zajęty → `EmailException` (409). Tworzy `User` z przyciętym imieniem, hashem BCrypt i `enabled = true`. Loguje tylko id (nie e-mail) |
| `login(email, password, clientIp)` | Buduje klucze `email:<adres>` i `ip:<adres IP>`. Gdy któryś jest zablokowany → `TooManyLoginAttemptsException` (429). Woła `authenticationManager.authenticate(...)` (sprawdza hasło BCryptem). Sukces: zeruje licznik dla e-maila, zwraca nowy JWT z aktualną wersją tokenu. Porażka: zwiększa oba liczniki i rzuca wyjątek dalej (→ 401) |
| `logout(Long userId)` | `user.revokeTokens()` — unieważnia wszystkie tokeny użytkownika na wszystkich urządzeniach |

### 9.3. `LoginAttemptService`

Licznik nieudanych logowań w pamięci (`ConcurrentHashMap<String, Attempts>`). Rekord
`Attempts(count, windowStart)` z metodą `expired(now)` — okno trwa `WINDOW = 15 minut`.

- `isBlocked(key, maxFailures)` — usuwa wygasły wpis, zwraca `count ≥ maxFailures`,
- `loginFailed(key)` — atomowo (`compute`) zaczyna nowe okno albo zwiększa licznik; gdy mapa
  przekroczy `CLEANUP_THRESHOLD = 10 000` wpisów, usuwa wszystkie wygasłe (ochrona pamięci),
- `loginSucceeded(key)` — usuwa wpis.

### 9.4. `UserService`

| Metoda | Działanie |
|---|---|
| `getUserByEmail(email)` | Użytkownik albo `UserException` (404) |
| `getCurrentUser()` | Bierze e-mail z `SecurityContextHolder` i wczytuje użytkownika — używane przez serwisy, którym kontroler nie przekazuje użytkownika |
| `updateUser(currentEmail, UpdateUserRequest)` | Wczytuje i woła `updateExistingUserWithPatch` |
| `updateExistingUserWithPatch(user, request)` | Imię zmienia od razu. Zmiana e-maila lub hasła wymaga poprawnego `currentPassword` (inaczej `InvalidCurrentPasswordException` → 400). Nowy e-mail musi być wolny. Po zmianie e-maila lub hasła `revokeTokens()` — trzeba się zalogować ponownie |
| `deleteUser(email)` | **Pseudonimizacja zamiast usuwania** (bo transakcje i przelewy wskazują na autora): e-mail → `Deleted_<id>_<uuid>_@deleted.invalid`, imię → `DELETED`, losowe hasło, `enabled = false`, przekazanie własności grup |
| `handOverOwnedGroups(user)` (prywatna) | W każdej grupie, której właścicielem był odchodzący, nowym właścicielem zostaje aktywny członek z najniższym id (albo nikt) |

### 9.5. `UserGroupService`

| Metoda | Działanie |
|---|---|
| `getById(id)` | Grupa albo `GroupException` (404) |
| `isMember(user, group)` (statyczna) | Czy grupa jest w `user.getUserGroups()` (porównanie po id) |
| `ensureUserIsMember(user, group)` | Jak wyżej, ale rzuca `AccessDeniedException` (obecnie nieużywana) |
| `ensureUserIsOwner(user, group)` (statyczna) | `AccessDeniedException`, gdy użytkownik nie jest właścicielem |
| `createGroup(CreateGroupRequest)` | Tworzy grupę z bieżącym użytkownikiem jako właścicielem i członkiem, potem `categoryService.createDefaultCategories(group)` |

### 9.6. `InvitationService`

Stała `VALID_DAYS = 1` — zaproszenie ważne dobę.

`inviteUserToGroup(inviterEmail, groupId, rawEmail)`: zapraszający musi być właścicielem grupy;
adres zaproszonego jest normalizowany; jeżeli ktoś z tym e-mailem już jest w grupie →
`alreadyMember` (409). Tworzy `GroupInvitation` z losowym `UUID` jako tokenem i datą wygaśnięcia
(obciętą do sekund). Zwraca `InvitationResponse` z tokenem — **aplikacja nie wysyła e-maili**,
właściciel przekazuje token zaproszonemu sam (np. komunikatorem).

`acceptInvitation(token, userEmail)` — kolejne kontrole, każda z innym kodem HTTP:
token nieznany → 404, już przyjęty → 409, wygasły → 410 (*Gone*), e-mail zalogowanego ≠ e-mail
z zaproszenia → 403, już członek → 409. Na końcu dodaje grupę do użytkownika i użytkownika do grupy,
oznacza zaproszenie jako przyjęte.

### 9.7. `CategoryService`

Stała `DEFAULT_CATEGORIES` — rekordy `DefaultCategory(name, color, type)`: Jedzenie, Mieszkanie,
Transport, Zdrowie, Rozrywka, Inne wydatki (wydatki) oraz Wynagrodzenie, Inne przychody (przychody).

| Metoda | Działanie |
|---|---|
| `createCategory(CreateCategoryRequest)` | Odrzuca typy zarezerwowane (saldo początkowe). Ustala grupę (`resolveGroup`). Sprawdza duplikat nazwy+typu w grupie → 409. Zapisuje z kolorem wielkimi literami |
| `getAllCategories()` | Kategorie systemowe + grup użytkownika |
| `createDefaultCategories(group)` | Tworzy 8 domyślnych kategorii dla nowej grupy |
| `updateCategory(id, UpdateCategoryRequest)` | Tylko kategoria edytowalna (`editableCategory`). Zmiana typu dozwolona, gdy kategoria nie jest używana. Kontrola duplikatu. Łata pola przez `updateCategoryWithPatch` (zmieniane są tylko pola podane w żądaniu — semantyka PATCH) |
| `deleteCategoryById(id)` | Tylko nieużywana (brak transakcji, budżetów, płatności cyklicznych) → inaczej 409 |
| `editableCategory(id)` (prywatna) | Kategoria istnieje, nie jest systemowa (→ 400), należy do grupy użytkownika (→ 404) |
| `resolveGroup(user, groupId)` (statyczna) | Podane `groupId` musi być grupą użytkownika (→ 403). Bez `groupId`: brak grup → „Create a group first”, więcej niż jedna → „Choose a group”, jedna → ta |
| `groupIds(user)` (statyczna) | Lista id grup użytkownika; gdy pusta, zwraca `[-1]` — zapytanie `IN ()` z pustą listą byłoby błędem SQL, a `-1` nie pasuje do żadnej grupy. Ta metoda jest używana przez wiele serwisów |
| `isInUse(categoryId)` (prywatna) | Transakcje, budżety lub płatności cykliczne z tą kategorią |

### 9.8. `SubcategoryService`

| Metoda | Działanie |
|---|---|
| `createSubcategory(request)` | Kategoria musi być widoczna dla użytkownika. Podkategoria w kategorii użytkownika należy do grupy tej kategorii; w kategorii systemowej — do grupy wskazanej przez `groupId` (użytkownik może dodać własną podkategorię do np. „Korekta salda”) |
| `getAllSubcateries()` | Podkategorie widoczne (systemowe + grup użytkownika) |
| `updateSubcategory(id, request)` | Zmiana nazwy/opisu; zmiana `categoryId` wywołuje `moveToCategory` |
| `moveToCategory(user, sub, targetId)` (prywatna) | Docelowa kategoria musi mieć ten sam typ i pasować do grupy. **Przenosi też wszystkie transakcje i płatności cykliczne tej podkategorii** do nowej kategorii (zapytania `UPDATE`), żeby nie powstała niespójność kategoria–podkategoria |
| `deleteSubcategoriesById(id)` | Usuwa podkategorię edytowalną |
| `visibleCategory`, `editableSubcategory` (prywatne) | Kontrole dostępu analogiczne jak w `CategoryService` |



Usunięcie podkategorii, do której są przypisane transakcje, kończy się błędem klucza obcego w bazie;
`GlobalExceptionHandler` zamienia go na 409 „This item is in use…”.

### 9.9. `AccountService`

Zależności: repozytoria kont, użytkowników, transakcji, kategorii, podkategorii, przelewów,
płatności cyklicznych, celów, kredytów oraz `UserService`.

| Metoda | Działanie |
|---|---|
| `createAccount(request, userId)` | Kredytu nie da się tu założyć (→ 400, kredyty przez `/api/loans`). Grupa z żądania musi być grupą użytkownika (→ 403). Waluta wielkimi literami. Nieruchomość nigdy nie jest „do wydania”. Gdy saldo początkowe > 0, tworzy transakcję `INITIAL_BALANCE` z podaną datą (albo dzisiejszą) przez `createInitialTransaction` |
| `getAccountsVisibleForUser(userId)` | Aktywne konta wszystkich grup użytkownika |
| `getArchivedAccount()` | Konta zarchiwizowane (użytkownik z `getCurrentUser()`) |
| `updateAccount(id, request)` | Konto musi być w grupie użytkownika; zmiany przez `updateExistingAccountWithPatch` |
| `updateExistingAccountWithPatch(account, request)` | Reguły zmian: nazwa — zawsze; **typ** — nie na/z kredytu; na/z nieruchomości tylko, gdy konto nie ma przychodów, wydatków ani przelewów; po zmianie na nieruchomość wyłącza „do wydania”; **waluta** — tylko gdy saldo = 0 i brak historii; **saldo** — nigdy wprost (→ 400, „zrób korektę”); „do wydania” nie dla kredytu i nieruchomości |
| `deleteAccountById(id, userId)` | Tylko właściciel grupy. Blokuje, gdy konto ma transakcje inne niż salda początkowe, przelewy albo spłaty kredytu (→ 400, „zarchiwizuj”). Sprząta w kolejności: płatności cykliczne, odpięcie od celów, odpięcie jako domyślne konto kredytu, rekord kredytu, transakcje otwarcia, konto |
| `archiveAccount(id, userId)` | Tylko właściciel; konto nie może być już zarchiwizowane i musi mieć saldo 0. Ustawia `deletedAt = teraz` i `availableForSpending = false` |
| `unarchiveAccount(id, userId)` | Tylko właściciel; czyści `deletedAt` |
| `revalueProperty(id, userId, request)` | Wycena nieruchomości: blokuje wiersz konta, sprawdza typ i archiwum, liczy różnicę `nowa wartość − saldo`. Jeżeli ≠ 0, tworzy transakcję `ADJUSTMENT` na tę różnicę (może być ujemna) w kategorii systemowej „Korekta salda”, podkategorii „Wycena nieruchomości”, z opisem z żądania albo „Aktualizacja wyceny”, i ustawia saldo na nową wartość |
| `createInitialTransaction(...)` (prywatna) | Transakcja `INITIAL_BALANCE` w kategorii systemowej |
| `getOwnedAccount(id, userId)` (prywatna) | Konto z grupy użytkownika albo `AccountException` |
| `requireGroupOwner(account, userId)` (prywatna) | `AccessDeniedException`, gdy użytkownik nie jest właścicielem grupy |

### 9.10. `AccountBalanceService` — serce poprawności sald

Wszystkie zmiany sald, które dotyczą więcej niż jednego konta (przelewy, spłaty kredytów), przechodzą
tędy. Gwarantuje trzy rzeczy: blokadę wierszy, stałą kolejność blokowania (brak zakleszczeń) i
sprawdzenie reguł sald **przed** zapisaniem czegokolwiek.

| Metoda | Działanie |
|---|---|
| `transfer(fromId, toId, sourceAmount, receivedAmount)` | Waliduje (dwa różne konta, kwoty > 0). Buduje mapę zmian `{from: −source, to: +received}` i woła `applyChanges` |
| `replaceTransfer(original, newFromId, newToId, newSource, newReceived)` | Edycja przelewu jako **jedna** zmiana sald: cofa stary przelew (+ na stare źródło, − na stary cel) i dodaje nowy. Zmiany na tym samym koncie sumują się (`Map.merge`), więc reguła salda jest sprawdzana na wyniku końcowym, a nie po cofnięciu i osobno po dodaniu |
| `applyDeltas(Map<Long, BigDecimal>)` | Ogólna wersja dla spłat kredytów: pomija zmiany zerowe, blokuje konta, sprawdza i stosuje. Zwraca zablokowane konta |
| `validateAmounts(...)` (prywatna) | `IllegalArgumentException` przy złych danych |
| `add(changes, id, amount)` (prywatna) | `changes.merge(id, amount, BigDecimal::add)` |
| `applyChanges(changes, fromId, toId)` (prywatna) | Blokuje konta, odrzuca przelew z/na konto zarchiwizowane, woła `checkAndApply` |
| `lockAll(changes)` (prywatna) | Blokuje konta przez `findByIdWithLock` **w kolejności rosnących id** (`TreeSet`). Gdyby dwa równoległe przelewy A→B i B→A blokowały w odwrotnej kolejności, mogłyby czekać na siebie w nieskończoność (zakleszczenie) |
| `checkAndApply(changes, accounts)` (prywatna) | Najpierw sprawdza **wszystkie** zmiany (archiwum, `checkBalanceAfter`), dopiero potem zapisuje nowe salda — nie ma stanu „połowicznie zapisanego” |
| `checkBalanceAfter(account, delta)` (statyczna) | Dla kredytu: wpłata nie może sprawić, że saldo stanie się dodatnie (nadpłata ponad dług → 400 z kwotą pozostałego długu). Dla pozostałych: wypłata nie może zejść poniżej zera → `InsufficientFundsException` (422) |

### 9.11. `TransactionService`

Stałe: `MAX_PAGE_SIZE = 200`, `NEWEST_FIRST` (sortowanie: data malejąco, potem id malejąco).
Rekord `TransactionPage(Page<Transaction> page, List<CurrencyTotalsDTO> totals)`.

| Metoda | Działanie |
|---|---|
| `createTransaction(request, userEmail)` | Wczytuje użytkownika, konto **z blokadą** (`getAccessibleAccount`), kategorię i opcjonalną podkategorię. `validateCategory`: typ kategorii = typ transakcji, podkategoria należy do kategorii, obie pasują do grupy konta. Odrzuca: typy salda początkowego, przychód na kredycie, cokolwiek poza korektą na nieruchomości, kwotę ≤ 0. `applyBalanceChange` zmienia saldo. Data domyślnie dzisiejsza |
| `getTransactions(groupId, email, month, year, type, categoryId, mine)` | Lista bez stronicowania. Buduje `Specification` z zakresu (`scope`) i opcjonalnych filtrów |
| `getTransactionPage(email, filter, page, size)` | Waliduje stronę (0+, rozmiar 1–200) i zakres dat. Składa filtry: zakres dat, typ, kategoria, konto, tekst `q`. Zwraca stronę wyników i sumy według walut dla całego filtra |
| `scope(user, groupId, mine)` (statyczna) | Podana grupa musi być grupą użytkownika (→ 403). Bez grupy: wszystkie grupy użytkownika. `mine = true` zawęża do transakcji autora |
| `deleteTransactionById(id)` | `editableTransaction` (członek grupy + autor albo właściciel grupy). Salda początkowego i części spłaty kredytu nie wolno usuwać. Cofa wpływ na saldo (`applyBalanceChange` z kwotą ze znakiem minus) i usuwa |
| `updateTransaction(id, request)` | Te same kontrole. Ustala nową kategorię i podkategorię (`resolveSubcategory`). Zmiana kwoty zmienia saldo o różnicę `nowa − stara`. Łata opis i datę |
| `resolveSubcategory(current, category, subId, clear)` (prywatna) | `clear` → brak; podane `subId` → ta; zmieniono kategorię, a stara podkategoria do niej nie należy → brak; inaczej bez zmian |
| `applyBalanceChange(account, type, amount)` (prywatna) | `delta = type.signed(amount)`; dla kredytu saldo nie może stać się dodatnie. **Dla zwykłych kont nie ma tu kontroli ujemnego salda** — wydatek może zejść poniżej zera (inaczej niż przelew) |
| `rejectLoanPaymentPart(id)` (prywatna) | 409, gdy transakcja to odsetki/opłata ze spłaty kredytu |

### 9.12. `TransactionSpecification`

Fabryka filtrów `Specification<Transaction>` (każdy to lambda `(root, query, cb) -> Predicate`),
które łączy się metodą `and(...)`:
`belongsToGroup(groupId)`, `inGroups(ids)`, `hasUser(userId)`, `hasType(type)`, `hasCategory(id)`,
`hasAccount(id)`, `inMonth(month, year)`, `from(date)`, `to(date)` oraz `matches(text)`.

`matches` szuka tekstu bez względu na wielkość liter w opisie, nazwie kategorii i nazwie podkategorii
(`LEFT JOIN`, bo podkategoria bywa pusta). Znaki specjalne `LIKE` (`%`, `_`, `\`) są poprzedzane
ukośnikiem, więc wpisanie „50%” szuka dosłownie „50%”, a nie „50 i cokolwiek”.

### 9.13. `TransferService`

| Metoda | Działanie |
|---|---|
| `createTransfer(request, email)` | `validateTransfer` (oba konta, różne). Konta muszą należeć do grup autora (→ 403). Kredyt i nieruchomość są wykluczone (`rejectLoanAccounts`). `resolveRate` ustala kurs, `receivedAmount` liczy kwotę docelową. `accountBalanceService.transfer` zmienia salda. Zapisuje `Transfer` |
| `getTransfers(email, accountId, month, year, groupId, mine)` | Przelewy z grup użytkownika z filtrami (`findVisible`) |
| `getTransferById(id, email)` | Przelew widoczny dla członka grupy dowolnego z dwóch kont |
| `updateTransfer(id, request, email)` | `getTransferForWrite` (blokada + uprawnienia), kontrole jak przy tworzeniu (dla starych i nowych kont), `replaceTransfer` przelicza salda w jednym kroku, aktualizuje pola |
| `deleteTransfer(id, email)` | Odwrotny przelew sald (`transfer(to, from, received, amount)`), usunięcie |
| `resolveRate(request, from, to)` (prywatna) | Kwota > 0 i maks. 2 miejsca po przecinku. Ta sama waluta → kurs musi być pusty lub 1, zwraca 1. Różne waluty → kurs wymagany, > 0, maks. 12 miejsc |
| `receivedAmount(source, rate)` (prywatna) | `source × rate` zaokrąglone `HALF_UP` do groszy; 0 po zaokrągleniu → 400 |
| `getTransferForWrite(id, email)` (prywatna) | Blokuje przelew. Zmienić go może autor albo właściciel grupy konta źródłowego (→ `SecurityException`, 403) |
| `validateUserOwnsAccount(user, from, to)` (prywatna) | `group.getUsers().contains(user)` dla obu kont |

### 9.14. `AccountHistoryService`

`getHistory(accountId, userId)` — wyciąg z konta. Sprawdza członkostwo w grupie konta. Zbiera
transakcje konta (kwota ze znakiem) i przelewy (wychodzący ze znakiem minus i kontrahentem
„na konto X”, przychodzący z kwotą otrzymaną). Lokalny rekord `Row(date, created, id, entry)` pozwala
posortować wpisy po dacie, potem dacie utworzenia, potem id. Saldo otwarcia liczy **wstecz**:
`opening = saldo bieżące − suma wszystkich wpisów`. Następnie przechodzi po kolei i dla każdego wpisu
dopisuje saldo po operacji (`running`). Zwraca `AccountHistoryDTO`.

### 9.15. `HistoricalBalanceService`

`calculate(groupIds, date)` — salda kont grup **na wskazany dzień**, liczone od zera z historii:

1. wszystkie konta grup (także zarchiwizowane), każde zaczyna od 0,
2. dodaje kwoty ze znakiem wszystkich transakcji do tej daty,
3. dodaje przelewy do tej daty (− z konta źródłowego, + kwota otrzymana na docelowe),
4. `addEstimatedLoanDebt` — dla kredytów, których saldo otwarcia (`LIABILITY_OPENING`) wprowadzono
   z datą późniejszą niż `date`, szacuje dług na ten dzień z harmonogramu (`LoanCalculator.estimatedOutstanding`).
   Bez tego wykres majątku pokazywałby brak długu przed dniem, w którym kredyt dodano do aplikacji,
5. sumuje salda: razem, oszczędności, inwestycje, zobowiązania, nieruchomości.

Jeżeli niezerowe salda są w różnych walutach, rzuca `IllegalStateException` (400) — raport
historyczny nie przelicza walut.

### 9.16. `BudgetService`

Stałe: `WARNING_THRESHOLD = 80` (%), `HUNDRED`.

| Metoda | Działanie |
|---|---|
| `getBudgets(userId, month, year)` | Okres (`period`, domyślnie bieżący miesiąc, rok 2000–2100). Dla każdej waluty budżetów raz liczy wydatki po kategoriach (`spentByCategory`, cache w mapie). Zwraca DTO posortowane od najbardziej wykorzystanego |
| `createBudget(userId, request)` | Kategoria widoczna dla użytkownika i typu `EXPENSE`; waluta domyślnie `PLN`; bez duplikatu kategoria+waluta (→ 400) |
| `updateBudget`, `deleteBudget` | Tylko budżet tego użytkownika (→ 404) |
| `statusNow(userId, budget)` (prywatna) | DTO z wydatkami bieżącego miesiąca |
| `spentByCategory(userId, currency, start, end)` (prywatna) | Mapa id kategorii → suma wydatków (ze wszystkich grup użytkownika, w danej walucie) |
| `toDTO(budget, spent, period)` (statyczna) | `percent = spent × 100 / amount` (1 miejsce), `remaining = amount − spent`, status: `EXCEEDED` gdy > 100%, `WARNING` gdy ≥ 80%, inaczej `OK` |

### 9.17. `RecurringTransactionService`

Stałe: `MAX_CATCH_UP = 24` (ile zaległych terminów najwyżej zaksięgować za jednym razem),
`MAX_OCCURRENCES = 500` (bezpiecznik pętli w podglądzie).

| Metoda | Działanie |
|---|---|
| `getAll(userId)` | Płatności użytkownika jako DTO z miesięcznym kosztem |
| `create(userId, request)` | Tylko przychód lub wydatek; koniec nie przed startem. `nextDate = startDate`. Konto przez `accessibleAccount` (członkostwo, nie archiwum, nie kredyt, nie nieruchomość). Kategoria przez `applyCategory` |
| `update(userId, id, request)` | Łatanie pól. Nowa `nextDate` ustawia też `startDate` (nowa kotwica dnia miesiąca). Po zmianie konta kategoria jest sprawdzana ponownie (musi pasować do grupy nowego konta). Koniec nie przed najbliższym terminem |
| `delete(userId, id)` | Usuwa |
| `post(userId, id, request)` | Ręczne zaksięgowanie: tylko aktywna; kwota i data z żądania albo z szablonu; tworzy transakcję, `advance()` |
| `skip(userId, id)` | Tylko `advance()` — pominięcie terminu |
| `upcoming(userId, from, to)` | Podgląd terminów w oknie (domyślnie dziś + 60 dni, maks. 400 dni). Dla każdej aktywnej płatności generuje kolejne daty do końca okna/końca płatności. Flagi: `overdue` (przed dziś), `next` (pierwszy termin) |
| `findDueForAutoPost(date)` | Id płatności do automatycznego zaksięgowania |
| `autoPost(id, today)` | Własna transakcja na **jedną** płatność (błąd jednej nie psuje innych). Jeżeli konto zarchiwizowane — dezaktywuje. Księguje kolejne zaległe terminy aż do dziś, najwyżej 24 |
| `deactivate(id)` | `active = false` |
| `createTransaction(recurring, amount, date)` (prywatna) | Buduje `CreateTransactionRequest` i woła `TransactionService.createTransaction` — **ta sama ścieżka co ręczna transakcja**, więc wszystkie reguły i zmiana salda działają identycznie |
| `label(r)` | Opis transakcji: opis szablonu, a gdy go nie ma — nazwa podkategorii albo kategorii |
| `toDTO(r)` (statyczna) | DTO z `monthlyEstimate = amount × frequency.perMonth()` |

### 9.18. `RecurringTransactionScheduler`

`@Configuration` + `@EnableScheduling` (włącza harmonogram Springa).
- `onStartup()` z `@EventListener(ApplicationReadyEvent.class)` — po starcie aplikacji od razu księguje
  zaległe płatności (np. gdy komputer był wyłączony o 6:15),
- `processDue()` z `@Scheduled(cron = "${app.recurring.cron:0 15 6 * * *}")` — codziennie o 6:15.
  Dla każdej należnej płatności woła `autoPost`; gdy ta rzuci wyjątek (np. kategoria usunięta,
  kredyt spłacony), loguje ostrzeżenie i dezaktywuje płatność, żeby nie próbować w nieskończoność.

### 9.19. `SavingsGoalService`

Stałe: `HUNDRED`, `DEFAULT_COLOR = "#14A36B"`.

| Metoda | Działanie |
|---|---|
| `getGoals(userId)` | Cele użytkownika jako DTO |
| `create(userId, request)` | Powiązane konto (opcjonalne) musi być dostępne i nie może być kredytem; wtedy waluta celu = waluta konta. Bez konta waluta z żądania albo `PLN`. Kwota startowa opcjonalna |
| `update(userId, id, request)` | Łatanie; flagi `clearTargetDate`, `clearAccount` pozwalają wyczyścić pole (sam `null` w JSON-ie znaczy „bez zmian”) |
| `contribute(userId, id, request)` | Tylko dla celu **bez** konta (przy koncie postęp = saldo konta). Kwota ≠ 0; ujemna to wypłata, ale suma nie może spaść poniżej 0 |
| `delete(userId, id)` | Usuwa |
| `toDTO(goal, today)` (statyczna) | `current` = saldo aktywnego powiązanego konta albo `savedAmount`; `remaining`, `percent`, `completed`. Gdy jest termin: `monthsLeft` (różnica miesięcy kalendarzowych) i `monthlyNeeded = remaining / monthsLeft` (zaokrąglone w górę, żeby na pewno zdążyć) |



### 9.20. `LoanService`

| Metoda | Działanie |
|---|---|
| `create(userId, request)` | Grupa musi być grupą użytkownika. Data startu nie w przyszłości. Data salda (`balanceDate`, domyślnie dziś) między startem a dziś. Tworzy **konto** typu `LOAN` z saldem `−outstandingPrincipal` (dług do spłaty na dzień `balanceDate`), niedostępne do wydania. Tworzy **`Loan`** z parametrami (domyślnie stopa stała, nadpłata skraca okres). Opcjonalne domyślne konto płatnika (`paymentAccount`). Dopłata (`setSubsidy`). Na koniec transakcja **`LIABILITY_OPENING`** na kwotę długu z datą `balanceDate` — to ona tłumaczy w historii, skąd wzięło się ujemne saldo |
| `getLoans(userId)` | Kredyty z aktywnych kont użytkownika, każdy z podsumowaniem spłat (`totalsForLoan`) |
| `getLoan(userId, id)` | Jeden kredyt |
| `update(userId, id, request)` | Łatanie parametrów (nie na koncie zarchiwizowanym). Nazwa jest polem konta. Flagi `clearDefaultPaymentAccount`, `clearSubsidy`. Po zmianie oprocentowania sprawdza, czy stopa dopłaty nie jest wyższa od nowej stopy |
| `setSubsidy(loan, rate, endDate)` (statyczna) | Data końca bez stopy → 400; stopa dopłaty ≤ stopa kredytu; koniec nie przed startem |
| `paymentAccount(accountId, userId, currency)` (prywatna) | Konto płatnika: dostępne, aktywne, nie kredyt, nie nieruchomość, ta sama waluta co kredyt |
| `createOpeningTransaction(...)` (prywatna) | Transakcja `LIABILITY_OPENING`, opis „Saldo początkowe kredytu” |
| `toDTO(loan, today, totals)` (statyczna) | `outstanding = −saldo konta`, `repaid = original − outstanding` (nie mniej niż 0), `percentRepaid` (maks. 100), najbliższa rata (dla spłaconego `null`; jeżeli rata za ten miesiąc już zapłacona, liczy od dnia po niej), sumy spłat |

### 9.21. `LoanCalculator` — matematyka kredytu

Klasa statyczna (prywatny konstruktor). Stałe: `DAYS_IN_YEAR_PERCENT = 36500` (365 dni × 100%),
`TWELVE_HUNDRED = 1200` (12 miesięcy × 100%), `MC = MathContext.DECIMAL64` (16 cyfr znaczących dla
potęgowania).

Rekordy:
- `Input(kind, date, outstanding, interestFrom, annualRate, subsidizedRate, installmentType,
  plannedEndDate, previousPrincipal)` — dane do podpowiedzi (pełny opis pól w Javadoc klasy),
- `Suggestion(principal, interest, subsidy, fee, interestFrom, interestDays, remainingInstallments)`
  z metodą `payerAmount() = kapitał + odsetki − dopłata + opłata`.

| Metoda | Wzór / działanie |
|---|---|
| `suggest(Input)` | Dla wypłaty lub spłaconego długu — same zera. Inaczej: dni od ostatniej spłaty; **odsetki dzienne** `interest(outstanding, annualRate, days)`; gdy jest dopłata — odsetki po stopie dopłaty i **dopłata = różnica**; liczba pozostałych rat; kapitał raty (`installmentPrincipal`) tylko dla `INSTALLMENT` (nadpłata ma kapitał wpisywany ręcznie) |
| `interest(outstanding, ratePercent, days)` | `outstanding × rate × days / 36500`, zaokrąglone do groszy. To metoda „rzeczywista/365”, której używa większość polskich banków |
| `remainingInstallments(date, plannedEnd)` | Liczba miesięcy od miesiąca `date` do miesiąca końca włącznie, minimum 1 |
| `installmentPrincipal(in, remaining)` (prywatna) | Rata równa → `annuityPrincipal`. Rata malejąca → część kapitałowa z poprzedniej raty (jest stała, dopóki nadpłata „zmniejsz ratę” jej nie przeliczy), a gdy jej nie ma: `outstanding / remaining`. Ostatnia rata zawsze wyrównuje do całego długu; kapitał nigdy nie przekracza długu |
| `annuityPrincipal(outstanding, rate, n)` (prywatna) | Rata annuitetowa `P = K·q·(1+q)^n / ((1+q)^n − 1)`, gdzie `q = rate/1200` (miesięczna stopa), część kapitałowa = `P − K·q`. Przy stopie 0 po prostu `K/n` |
| `estimatedOutstanding(loan, balanceDate, outstandingAtBalanceDate, date)` | Szacuje dług w przeszłości: przed startem 0, od `balanceDate` — znana kwota. Pomiędzy: z harmonogramu liczy, jaka część kapitału została spłacona do `date` w stosunku do spłaconej do `balanceDate`, i proporcjonalnie rozkłada faktycznie spłaconą kwotę |
| `installmentsDue(loan, date)` | Ile rat minęło do daty (pierwsza rata miesiąc po starcie, w `paymentDay`) |
| `repaidShare(loan, k)` | Udział spłaconego kapitału po `k` ratach: dla annuitetu `((1+q)^k − 1) / ((1+q)^n − 1)`, dla malejącej `k/n` |

### 9.22. `LoanPaymentService` — spłaty kredytu

Najbardziej rozbudowany serwis (≈430 linii). Każda spłata to **trzy powiązane zapisy** utrzymywane
w zgodzie przez `syncParts`:

- **przelew kapitału** — rata/nadpłata: z konta płatnika na konto kredytu (dług maleje);
  wypłata transzy: z konta kredytu na konto płatnika (dług rośnie),
- **wydatek „Odsetki”** na koncie płatnika (kwota po dopłacie) w kategorii „Kredyty i pożyczki”,
- **wydatek „Prowizje i opłaty”** na koncie płatnika.

Dzięki temu odsetki i opłaty pojawiają się w wydatkach, raportach i budżetach jak każdy inny koszt,
a spłata kapitału — jak przelew (nie jest kosztem, tylko zamianą gotówki na mniejszy dług).

| Metoda | Działanie |
|---|---|
| `record(userId, loanId, request)` | `activeLoan` (dostęp, konto nie w archiwum). `Amounts.of` waliduje kwoty. `payerAccount` sprawdza konto. `addDeltas` liczy zmiany sald, `applyDeltas` je stosuje (z blokadą i regułami). Tworzy `LoanPayment`, `fill` uzupełnia pola, `syncParts` tworzy przelew i wydatki. Zwraca DTO z długiem po spłacie |
| `update(userId, loanId, paymentId, request)` | Cofnięcie starej spłaty (`sign = −1`) i zapis nowej (`+1`) w **jednej** mapie zmian — reguły salda są sprawdzane na wyniku. Potem `fill` i `syncParts` aktualizują przelew i wydatki (tworzą, zmieniają albo usuwają, gdy kwota spadła do 0) |
| `delete(userId, loanId, paymentId)` | Cofa salda, usuwa wiersz spłaty i `flush()` (bo spłata wskazuje na przelew i wydatki — klucze obce), potem usuwa przelew i oba wydatki |
| `list(userId, loanId, from, to)` | Lista spłat. Dług po każdej spłacie liczy **od dzisiejszego salda wstecz**: dla każdej spłaty (od najnowszej) zapisuje bieżące `after`, potem dodaje jej kapitał (rata) albo odejmuje (wypłata) |
| `suggest(userId, loanId, kind, date)` | Podpowiedź do formularza. Data domyślna: dla raty — następny termin po ostatniej racie (albo od dziś), dla innych — dziś. Dług na dzień płatności: dzisiejszy + kapitał spłacony tego dnia lub później. Odsetki od daty ostatniej spłaty (albo ostatniego terminu raty). Dopłata, jeśli przysługuje. Część kapitałowa poprzedniej raty (`currentInstallmentPrincipal`). Domyślne konto płatnika i strategia nadpłaty |
| `currentInstallmentPrincipal(newestFirst)` (statyczna) | Idąc od najnowszej: nadpłata typu „zmniejsz ratę” → `null` (przelicz od nowa); rata z kapitałem → jej kapitał |
| `reconcile(userId, loanId, request)` | Uzgodnienie z wyciągiem banku. `diff = kwota z banku − dług w aplikacji`. Dług większy → **wydatek** „Prowizje i opłaty” na koncie kredytu (coś doliczono). Dług mniejszy → **korekta** „Korekta manualna”. Saldo konta kredytu zmienia się o `−diff` |
| `Amounts` (rekord) | `of(LoanPayment)` — kwoty zapisanej spłaty. `of(request, loan)` — zaokrągla, sprawdza: dopłata ≤ odsetki; rata musi mieć cokolwiek; nadpłata musi mieć kapitał; wypłata ma tylko kapitał i opcjonalną opłatę mniejszą od kapitału; data nie przed startem kredytu |
| `addDeltas(deltas, loan, payer, kind, amounts, sign)` (statyczna) | Spłata: płatnik `−(kapitał + odsetki po dopłacie + opłata)`, kredyt `+kapitał`. Wypłata: płatnik `+(kapitał − opłata)`, kredyt `−kapitał`. Mnoży przez `sign` (1 zapis, −1 cofnięcie) |
| `fill(...)`, `syncParts(...)`, `syncExpense(...)` (prywatne) | Uzupełnienie pól i utrzymanie zgodności przelewu i wydatków. Opisy w stylu „Hipoteka · rata · odsetki (dopłata 312.50)”, przycinane do 255 znaków |
| `payerAccount(...)` (prywatna) | Konto dostępne, aktywne, nie kredyt, nie nieruchomość, w walucie kredytu |
| `systemCategory`, `systemSubcategory` (prywatne) | Kategorie systemowe po kluczu (brak → 400 z odesłaniem do migracji V15) |
| `outstanding(loan)` (statyczna) | `−saldo konta kredytu` |
| `toDTO(payment, outstandingAfter)` (statyczna) | DTO spłaty z id powiązanego przelewu i transakcji |

### 9.23. `ReportService`

Prywatna `groupIds(email, groupId)`: wszystkie grupy użytkownika albo jedna wskazana (z kontrolą
członkostwa). `checkedMonth` odrzuca złe i przyszłe miesiące; `effectiveDate` — koniec miesiąca,
ale nie później niż dziś.

**`getMonthlyReport(email, month, year, groupId)`** — za jeden miesiąc:

| Pole | Wyliczenie |
|---|---|
| `income`, `expenses` | Suma transakcji `INCOME` / `EXPENSE` w miesiącu |
| `transfersToSavings` / `FromSavings` | Przelewy na / z kont `SAVINGS` |
| `netSavingsThisMonth` | wpłaty − wypłaty z oszczędności |
| `monthlyBalance` | przychody − wydatki |
| `loanPrincipalRepaid`, `loanOverpayments`, `loanDisbursements` | Kapitał z rat, nadpłat, wypłat w miesiącu |
| `loanCosts` | Wydatki w kategorii systemowej `LOAN_COSTS` (odsetki + opłaty) |
| `loanSubsidy` | Dopłaty |
| `totalOutflow` | wydatki + kapitał rat + nadpłaty (ile realnie „wyszło”) |
| `wealthBuilt` | oszczędności netto + spłacony kapitał + nadpłaty − wypłacone transze (o ile wzrósł majątek) |

**`getCumulativeReport(...)`** — narastająco do końca miesiąca: suma przychodów i wydatków od
początku, przelewy do/z oszczędności, **bieżące** salda (dostępne, oszczędności, inwestycje, wszystko),
salda **historyczne** na koniec miesiąca (`HistoricalBalanceService`), zobowiązania (`−suma sald kredytów`),
aktywa (`majątek netto + zobowiązania`), majątek netto (`suma wszystkich sald`), wartość nieruchomości,
majątek płynny (`aktywa − nieruchomości`), sumy kredytowe od początku.

**`getComprehensiveReport`** — oba raporty w jednym DTO.
**`getBalanceHistory(email, month, year, months, groupId)`** — `months` (1–36) punktów
`BalanceAtDateDTO`, każdy na koniec kolejnego miesiąca (dla wykresu majątku w czasie).

### 9.24. `ExportService` i `SimpleXlsxWriter`

Stała `TYPE_PL` — polskie nazwy typów transakcji (Przychód, Wydatek, Korekta, Saldo początkowe…).

| Metoda | Działanie |
|---|---|
| `transactionsCsv(userId, from, to, groupId)` | CSV: znak BOM na początku (Excel rozpozna UTF-8 i polskie znaki), separator `;`, końce linii `\r\n`, kwoty z przecinkiem dziesiętnym (`DecimalFormat` z polskimi symbolami), wydatki ze znakiem minus |
| `workbook(...)` | XLSX z arkuszami: **Transakcje**; **Podsumowanie** (dla każdego miesiąca i waluty: przychody, wydatki, bilans, stopa oszczędności = bilans/przychody × 100); **Przelewy** |
| `findTransactions(...)` (prywatna) | Z `groupId`: transakcje grupy (z kontrolą członkostwa); bez: **transakcje autora**. Filtry dat, sortowanie od najnowszych |
| `findTransfers(...)` (prywatna) | Przelewy autora w zakresie dat |
| `csv(String)` (statyczna) | Zabezpieczenie przed **CSV injection**: wartość zaczynająca się od `= + - @ tab CR` dostaje apostrof (Excel nie potraktuje jej jak formuły). Pola ze średnikiem, cudzysłowem lub nową linią są ujmowane w cudzysłowy |

`SimpleXlsxWriter` — **własny, minimalny generator plików XLSX bez zewnętrznych bibliotek** (Apache POI
waży kilkanaście MB). Plik XLSX to archiwum ZIP z plikami XML. Klasa ma enum `ColumnType`
(`TEXT, MONEY, DATE, NUMBER`), rekordy `Column(header, width, type)` i `Sheet(name, columns, rows)`.

- `addSheet(name, columns, rows)` — usuwa znaki niedozwolone w nazwie arkusza, przycina do 31 znaków
  (limit Excela), zwraca `this` (styl *fluent*),
- `toBytes()` — zapisuje do `ZipOutputStream`: `[Content_Types].xml`, `_rels/.rels`, `xl/workbook.xml`,
  `xl/_rels/workbook.xml.rels`, `xl/styles.xml` (style: nagłówek, kwota `#,##0.00`, data, liczba)
  i `xl/worksheets/sheetN.xml`,
- `sheetXml(sheet)` — zamrożony pierwszy wiersz, szerokości kolumn, nagłówek, potem wiersze. Daty
  zapisuje jako liczbę dni od 30.12.1899 (tak Excel przechowuje daty), `BigDecimal` jako liczby,
  tekst jako *inline string*,
- `ref(col, row)` — adres komórki (0 → `A`, 25 → `Z`, 26 → `AA`…),
- `xml(String)` — escapuje `& < > " '` i usuwa znaki sterujące niedozwolone w XML.



## 10. Pakiet `Mapper`

Mappery to komponenty Springa (`@Component`) zamieniające encje na DTO. Dzięki nim do klienta nigdy
nie trafia encja (np. `User` z hashem hasła) ani cykl relacji (grupa → konta → grupa…), który
zapętliłby serializację JSON. Każdy ma metodę dla jednego obiektu i dla listy (`stream().map(...).toList()`).

| Mapper | Metody | Uwagi |
|---|---|---|
| `AccountMapper` | `convertToDTO`, `convertToListDTO` | `users` = imiona członków grupy konta, `archived = deletedAt != null` |
| `CategoryMapper` | `convertToDTO`, `convertToListDTO` | `groupId` (`null` dla systemowych), `system` |
| `SubcategoryMapper` | `convertToDTO`, `convertToListDTO` | dodaje id i nazwę kategorii nadrzędnej |
| `TransactionMapper` | `convertToDTO`, `convertToListDTO` | autor (id, imię), kategoria, podkategoria (gdy jest), konto i jego waluta |
| `TransferMapper` | `convertToDTO`, `convertToDTOList` | oba konta (id, nazwa, typ, waluta), kwoty, kurs, autor |
| `UserMapper` | `convertToDTO`, `mapGroup` | grupy posortowane po id; członkowie grupy tylko aktywni (`isEnabled`), posortowani po id; `ownerId` |

DTO dla budżetów, kredytów, płatności cyklicznych i celów nie mają osobnych mapperów — tworzą je
statyczne metody `toDTO` w serwisach, bo wymagają dodatkowych wyliczeń (procenty, statusy, dług).

## 11. Pakiet `DTO`

DTO dzielą się na **żądania** (`Create…Request`, `Update…Request`, inne `…Request`) i **odpowiedzi**
(`…DTO`). Część to klasy z Lombokiem `@Data` (gettery, settery, `equals`, `toString`), nowsze to
rekordy Javy (`record`) — niezmienne i krótsze.

**Walidacja** odbywa się przez adnotacje Bean Validation, sprawdzane, gdy kontroler ma `@Valid`.
Najczęstsze:

| Adnotacja | Znaczenie |
|---|---|
| `@NotNull`, `@NotBlank` | pole wymagane / niepusty tekst |
| `@Size(max = …)` | długość tekstu |
| `@Pattern(regexp = "^[A-Za-z]{3}$")` | kod waluty z 3 liter |
| `@Pattern(regexp = "^#[0-9A-Fa-f]{6}$")` | kolor `#RRGGBB` |
| `@Pattern(regexp = ".*\\S.*")` | w PATCH: jeśli pole podane, nie może być samymi spacjami |
| `@DecimalMin("0.01")`, `@Digits(integer = 18, fraction = 2)` | kwota dodatnia, maks. 2 miejsca po przecinku |
| `@PastOrPresent` | data nie w przyszłości |
| `@Email` | poprawny adres |

**Semantyka PATCH**: w `Update…Request` wszystkie pola są opcjonalne; `null` znaczy „nie zmieniaj”.
Żeby wyczyścić pole, które może być puste, są osobne flagi `clear…` (np. `clearSubcategory`,
`clearEndDate`, `clearTargetDate`, `clearAccount`, `clearDefaultPaymentAccount`, `clearSubsidy`).

### 11.1. Żądania

| DTO | Pola (wymagane pogrubione) |
|---|---|
| `RegisterRequest` | **name** (≤100), **email**, **password** (8–64) |
| `AuthRequest` (`Controller/DTO`) | **email**, **password** |
| `UpdateUserRequest` | name, email, password, currentPassword |
| `CreateGroupRequest` | **groupName** |
| `InvitationRequest` | **groupId**, **email** |
| `InvitationTokenRequest` | **token** (≤64) |
| `CreateAccountRequest` | **name**, **accountType**, availableForSpending, **groupId**, **currency**, initialBalance (≥0), initialBalanceDate (nie w przyszłości) |
| `UpdateAccountRequest` | name, accountType, currency, balance (zawsze odrzucane w serwisie), availableForSpending |
| `PropertyValueRequest` | **value** (≥0), date, description |
| `CreateTransactionRequest` | **amount**, **type**, transactionDate, description, **accountId**, **categoryId**, subcategoryId |
| `UpdateTransactionRequest` | amount, description, transactionDate, categoryId, subcategoryId, clearSubcategory |
| `TransactionFilter` (rekord, nie z JSON) | groupId, mine, from, to, type, categoryId, accountId, q |
| `CreateTransferRequest` | **fromAccountId**, **toAccountId**, **amount**, exchangeRate, description, transferDate (używane też do PATCH) |
| `CreateCategoryRequest` | **name**, description, **color**, **type**, groupId |
| `UpdateCategoryRequest` | name, description, color, categoryType |
| `CreateSubcategoryRequest` | **name**, description, **categoryId**, groupId |
| `UpdateSubcategoryRequest` | name, description, categoryId |
| `CreateBudgetRequest` | **categoryId**, **amount**, currency |
| `UpdateBudgetRequest` | **amount** |
| `CreateRecurringTransactionRequest` | **type**, **amount**, description, **frequency**, **startDate**, endDate, autoPost, **accountId**, **categoryId**, subcategoryId |
| `UpdateRecurringTransactionRequest` | amount, description, frequency, nextDate, endDate, clearEndDate, autoPost, active, accountId, categoryId, subcategoryId, clearSubcategory |
| `PostRecurringRequest` | amount, date (oba opcjonalne) |
| `CreateSavingsGoalRequest` | **name**, **targetAmount**, currency, targetDate, accountId, initialAmount, color |
| `UpdateSavingsGoalRequest` | name, targetAmount, targetDate, clearTargetDate, accountId, clearAccount, color |
| `GoalContributionRequest` | **amount** (może być ujemna) |
| `CreateLoanRequest` | **name**, **groupId**, **currency**, lender, **originalPrincipal**, **outstandingPrincipal**, balanceDate, **startDate**, **termMonths** (1–600), **annualInterestRate** (0–100), **installmentType**, rateType, **paymentDay** (1–31), overpaymentStrategy, defaultPaymentAccountId, subsidizedRate, subsidyEndDate |
| `UpdateLoanRequest` | name, lender, termMonths, annualInterestRate, rateType, paymentDay, overpaymentStrategy, defaultPaymentAccountId, clearDefaultPaymentAccount, subsidizedRate, subsidyEndDate, clearSubsidy |
| `LoanPaymentRequest` | **kind**, **paymentDate**, **payerAccountId**, principalAmount, interestAmount, subsidyAmount, feeAmount, strategy, description |
| `ReconcileLoanRequest` | **outstanding**, date, description |

### 11.2. Odpowiedzi

| DTO | Zawartość |
|---|---|
| `AuthResponse` | `token` |
| `UserDTO` | id, name, email, groups (`UserGroupDTO`), createdAt, updatedAt |
| `UserGroupDTO` / `GroupMemberDTO` | id, name, ownerId, members / id, name |
| `InvitationResponse` | token, groupId, groupName, email, expiresAt |
| `AccountDTO` | id, name, currency, balance, accountType, availableForSpending, users, groupId, groupName, archived, createdAt, updatedAt |
| `AccountHistoryDTO` / `AccountHistoryEntryDTO` | konto, saldo bieżące i otwarcia, wpisy: kind (`TRANSACTION`/`TRANSFER_IN`/`TRANSFER_OUT`), id, data, typ, opis, kategoria, podkategoria, kolor, kontrahent, autor, kwota, saldo po |
| `TransactionDTO` | id, amount, type, description, transactionDate, createdDate, konto (id, nazwa, waluta), autor, kategoria, podkategoria |
| `TransactionPageDTO` / `CurrencyTotalsDTO` | content, page, size, totalElements, totalPages, totals / currency, income, expense |
| `TransferDTO` | id, kwoty, kurs, waluty, opis, data, oba konta (id, nazwa, typ), autor, daty audytu |
| `CategoryDTO`, `SubcategoryDTO` | j.w. z flagą `system` i `groupId` |
| `BudgetDTO` | id, kategoria (id, nazwa, kolor), amount, currency, month, year, spent, remaining, percent, status |
| `RecurringTransactionDTO` | wszystkie pola szablonu + nazwy konta i kategorii + `monthlyEstimate` |
| `UpcomingPaymentDTO` | recurringId, date, type, amount, currency, description, kategoria, konto, autoPost, overdue, next |
| `SavingsGoalDTO` | target, saved, current, remaining, percent, monthsLeft, monthlyNeeded, completed… |
| `LoanDTO` | parametry kredytu, dług, spłacono (kwota i %), najbliższa rata, sumy: kapitał z rat, nadpłaty, odsetki zapłacone, dopłaty, opłaty, liczba spłat, ostatnia spłata |
| `LoanPaymentDTO` | spłata z kwotami, `interestPaid`, `payerAmount`, id powiązanych zapisów, dług po spłacie |
| `LoanPaymentSuggestionDTO` | podpowiedź: kwoty, okres odsetek (`interestFrom`, `interestDays`), pozostałe raty, dług przed, konto płatnika |
| `MonthlyReportDTO`, `CumulativeReportDTO`, `ComprehensiveReportDTO` | raporty (rozdz. 9.23) — klasy z `@Builder` |
| `BalanceAtDateDTO` | balanceDate, currency, totalBalance, savingsBalance, investmentBalance, liabilitiesBalance, propertyBalance |
| `ApiError` | timestamp, status, error, message, path |

`CustomUserDetails` (`Controller/DTO`) to nie DTO JSON, tylko implementacja `UserDetails` Spring
Security: pola `id`, `username` (e-mail), `password`, `authorities` (puste — aplikacja nie ma ról),
`enabled`, `tokenVersion`. Dzięki polu `id` kontrolery mogą pobrać id użytkownika bez zapytania do bazy
(`@AuthenticationPrincipal CustomUserDetails user` → `user.getId()`).

## 12. Pakiet `Controller`

Kontrolery to `@RestController` z `@RequestMapping("/api/…")`. Są cienkie: odbierają żądanie, walidują
(`@Valid @RequestBody`), biorą zalogowanego użytkownika i oddają wynik serwisu jako `ResponseEntity`:

- `201 Created` przy tworzeniu (`ResponseEntity.status(HttpStatus.CREATED).body(...)`),
- `200 OK` przy odczycie i zmianie,
- `204 No Content` przy usuwaniu i wylogowaniu.

Zalogowany użytkownik jest pobierany na dwa sposoby: `@AuthenticationPrincipal CustomUserDetails`
(dostęp do `getId()`) albo `@AuthenticationPrincipal UserDetails` (tylko `getUsername()` = e-mail,
serwis szuka po e-mailu). Część kontrolerów nie pobiera go wcale, a serwis woła `userService.getCurrentUser()`.

| Kontroler | Bazowy URL | Metody (nazwa → HTTP) |
|---|---|---|
| `AuthController` | `/api/auth` | `register` POST `/register`; `login` POST `/login` (przekazuje `getRemoteAddr()` do limitu IP); `logout` POST `/logout` |
| `UserController` | `/api/users` | `getCurrentUser` GET `/me`; `updateUser` PATCH `/me`; `deleteUser` DELETE `/me` |
| `GroupController` | `/api` | `createGroup` POST `/groups` |
| `InvitationController` | `/api/invitations` | `invite` POST `/invite`; `accept` POST `/accept` |
| `AccountController` | `/api/accounts` | `getAccountHistory` GET `/{id}/history`; `createAccount` POST; `getAccounts` GET; `getArchivedAccounts` GET `/archived`; `updateAccount` PATCH `/{id}`; `revalueProperty` POST `/{id}/value`; `archiveAccount` PATCH `/{id}/archive`; `unarchiveAccount` PATCH `/{id}/unarchive`; `deleteAccount` DELETE `/{id}` |
| `TransactionController` | `/api/transactions` | `createTransaction` POST; `getTransactions` GET; `getTransactionPage` GET `/page` (składa `TransactionFilter`, zamienia `Page` na `TransactionPageDTO`); `deleteTransaction` DELETE `/{id}`; `updateTransaction` PATCH `/{id}` |
| `TransferController` | `/api/transfers` | `createTransfer` POST; `getTransfers` GET; `getTransferById` GET `/{id}`; `updateTransfer` PATCH `/{id}`; `deleteTransfer` DELETE `/{id}` |
| `CategoryController` | `/api/categories` | `createCategory` POST; `getAllCategories` GET; `deleteCategory` DELETE `/{id}`; `updateCategory` PATCH `/{id}` |
| `SubcategoryController` | `api/subcategories` | jak wyżej dla podkategorii |
| `BudgetController` | `/api/budgets` | `getBudgets` GET (`month`, `year`); `createBudget` POST; `updateBudget` PATCH; `deleteBudget` DELETE |
| `RecurringTransactionController` | `/api/recurring` | `getAll` GET; `upcoming` GET `/upcoming`; `create` POST; `update` PATCH; `delete` DELETE; `post` POST `/{id}/post` (ciało opcjonalne); `skip` POST `/{id}/skip` |
| `SavingsGoalController` | `/api/goals` | `getGoals`, `create`, `update`, `contribute` POST `/{id}/contribute`, `delete` |
| `LoanController` | `/api/loans` | `getLoans`, `getLoan`, `create`, `update`, `getPayments`, `suggest`, `recordPayment`, `updatePayment` (PUT), `deletePayment`, `reconcile` |
| `ReportController` | `/api/report` | `getMonthlyReport` `/monthly`; `getCumulativeReport` `/cumulative`; `getComprehensiveReport` `/comprehensive`; `getBalanceHistory` `/balance-history` |
| `ExportController` | `/api/export` | `exportTransactions` GET `/transactions` — format `csv` albo `xlsx` (inny → 400), nagłówek `Content-Disposition: attachment; filename="budgetmanager-RRRR-MM-DD.xlsx"`, odpowiedni `Content-Type` |

Daty w parametrach URL mają `@DateTimeFormat(iso = DATE)`, czyli format `RRRR-MM-DD`.

## 13. Pakiet `Exception`

### 13.1. Wyjątki domenowe

Wszystkie dziedziczą po `RuntimeException` (nie trzeba ich deklarować w `throws`, a `@Transactional`
wycofuje transakcję).

| Wyjątek | Komunikat | HTTP |
|---|---|---|
| `AccountException` | „Account not found with id: …” albo własny | 404 |
| `UserException` | „User not found with email/id: …” | 404 |
| `CategoryException`, `SubcategoryException`, `TransactionException`, `TransferException`, `GroupException` | „… not found with id: …” | 404 |
| `ResourceNotFoundException(resource, id)` | „Budget not found with id: 5” — ogólny | 404 |
| `EmailException` | „Email already exists: …” | 409 |
| `ConflictException` | dowolny konflikt (duplikat kategorii, kategoria w użyciu) | 409 |
| `InsufficientFundsException` (dziedziczy po `IllegalArgumentException`) | „Not enough balance in account …” | 422 |
| `InvalidCurrentPasswordException` | „Current password is incorrect” | 400 |
| `TooManyLoginAttemptsException` | „Too many failed login attempts. Try again in 15 minutes.” | 429 |
| `InvitationException` | ma pole `status`; fabryki `invalidToken()` 404, `alreadyAccepted()` 409, `expired()` 410, `emailMismatch()` 403, `alreadyMember()` 409 | z pola |

### 13.2. `JwtAuthenticationEntryPoint`

Implementuje `AuthenticationEntryPoint`. Spring Security woła `commence(...)`, gdy chroniony adres
odwiedza ktoś bez ważnego tokenu. Zamiast samodzielnie pisać odpowiedź, przekazuje wyjątek do
`HandlerExceptionResolver`, czyli do `GlobalExceptionHandler`. Dzięki temu 401 ma ten sam format JSON
co pozostałe błędy.

### 13.3. `GlobalExceptionHandler`

`@RestControllerAdvice` — przechwytuje wyjątki ze wszystkich kontrolerów. Prywatna metoda
`buildError(status, message, request)` tworzy `ApiError` (czas, kod, nazwa kodu np. `NOT_FOUND`,
komunikat, ścieżka). Mapowanie:

| Wyjątek | Kod | Komunikat |
|---|---|---|
| wyjątki „not found” (rozdz. 13.1), `NoResourceFoundException` | 404 | z wyjątku / „Not found” |
| `EmailException`, `ConflictException` | 409 | z wyjątku |
| `ConcurrencyFailureException`, `OptimisticLockException` | 409 | „The data was changed by someone else at the same time. Refresh and try again.” (konflikt `@Version` albo blokady) |
| `DataIntegrityViolationException` | 409 | „This item is in use and cannot be changed or deleted” (naruszenie klucza obcego lub unikalności w bazie) |
| `TooManyLoginAttemptsException` | 429 | z wyjątku |
| `InsufficientFundsException` | 422 | z wyjątku |
| `InvitationException` | z wyjątku | z wyjątku |
| `InvalidCurrentPasswordException`, `IllegalArgumentException`, `IllegalStateException` | 400 | z wyjątku |
| `MethodArgumentNotValidException` (błąd `@Valid`) | 400 | komunikaty wszystkich pól, rozdzielone `; ` |
| `ConstraintViolationException`, `TransactionSystemException` z taką przyczyną | 400 | komunikaty naruszeń (np. `@AssertTrue` z encji przy zapisie) |
| `MethodArgumentTypeMismatchException` | 400 | „Invalid value for parameter: X” |
| `HttpMessageNotReadableException` | 400 | „Invalid value for field: a.b” albo „Request body is missing or is not valid JSON” |
| `MissingServletRequestParameterException` | 400 | „Missing required parameter: X” |
| `DateTimeException` | 400 | „Invalid date: …” (np. 31 lutego) |
| `HttpRequestMethodNotSupportedException` | 405 | z nagłówkiem `Allow` |
| `HttpMediaTypeNotSupportedException` | 415 | „Content-Type must be application/json” |
| `AccessDeniedException`, `SecurityException` | 403 | ogólny / z wyjątku |
| `BadCredentialsException`, inne `AuthenticationException` | 401 | „Invalid email or password” |
| `InsufficientAuthenticationException` | 401 | „Session expired or missing token. Please log in again.” |
| `Exception` (wszystko inne) | 500 | „An unexpected error occurred…”, pełny stack trace tylko w logu |

Komunikaty są po angielsku; frontend tłumaczy je na polski tablicą wzorców `ERR_PL` w `index.html`.



## 14. Najważniejsze przepływy krok po kroku

### 14.1. Rejestracja i logowanie

```
POST /api/auth/register {name, email, password}
 └─ AuthController.register → @Valid RegisterRequest (hasło 8–64, e-mail poprawny)
     └─ AuthService.register
         ├─ normalizeEmail → "jan@x.pl"
         ├─ existsByEmail? → tak: EmailException → 409
         ├─ BCrypt(password, 12)
         └─ save(User)  [created_by = "SYSTEM", bo nikt nie jest zalogowany]
 ← 201 Created

POST /api/auth/login {email, password}
 └─ AuthController.login (+ adres IP klienta)
     └─ AuthService.login
         ├─ LoginAttemptService.isBlocked("email:…", 5) / ("ip:…", 20) → 429
         ├─ AuthenticationManager.authenticate
         │    └─ DaoAuthenticationProvider → CustomUserDetailsService.loadUserByUsername
         │         → porównanie BCrypt; złe hasło → BadCredentialsException → 401
         ├─ sukces: wyzerowanie licznika e-maila
         └─ JwtTokenProvider.createToken(email, tokenVersion)
 ← 200 {token: "eyJhbGciOiJIUzI1NiJ9…"}
```

Frontend zapisuje token w `sessionStorage` (`bm_token`), więc zamknięcie karty kończy sesję.

### 14.2. Każde kolejne żądanie (autoryzacja)

1. Przeglądarka wysyła `Authorization: Bearer <token>`.
2. `JwtAuthorizationFilter` → `validateToken` (podpis, data ważności).
3. `getAuthentication`: wczytanie użytkownika po e-mailu z tokenu, kontrola `enabled` i zgodności
   `ver` z `users.token_version`.
4. Ustawienie `SecurityContext` z `CustomUserDetails` (zawiera id użytkownika).
5. Spring Security przepuszcza żądanie do kontrolera; brak kontekstu na chronionym adresie →
   `JwtAuthenticationEntryPoint` → 401 JSON. Frontend na 401 wylogowuje i pokazuje ekran logowania.

### 14.3. Wylogowanie i unieważnienie tokenów

`POST /api/auth/logout` → `AuthService.logout` → `user.revokeTokens()` (`token_version + 1`). Od tej
chwili każdy token tego użytkownika (na każdym urządzeniu) ma nieaktualne `ver` i jest odrzucany
w kroku 3 powyżej. To samo dzieje się po zmianie hasła lub e-maila.

### 14.4. Grupa i zaproszenie

1. `POST /api/groups` → `UserGroupService.createGroup`: grupa, właściciel = twórca, twórca dodany
   do członków, 8 domyślnych kategorii.
2. Właściciel: `POST /api/invitations/invite {groupId, email}` → token UUID ważny 24 h.
3. Właściciel przekazuje token zaproszonej osobie.
4. Zaproszony (zalogowany na adres z zaproszenia): `POST /api/invitations/accept {token}` →
   dołączenie do grupy. Od teraz widzi konta, transakcje i kategorie grupy.

### 14.5. Nowe konto z saldem początkowym

`POST /api/accounts {name, accountType, groupId, currency: "pln", initialBalance: 1500, initialBalanceDate}`

1. `AccountService.createAccount` sprawdza, że to nie kredyt i że użytkownik jest w grupie.
2. Zapis konta z saldem 1500, walutą `PLN`.
3. Transakcja `INITIAL_BALANCE` 1500 z podaną datą w kategorii systemowej „Initial Balance”.
   Dzięki niej historia konta i salda historyczne „wiedzą”, skąd wzięło się 1500.

### 14.6. Wydatek: utworzenie, edycja, usunięcie

**Utworzenie** `POST /api/transactions {amount: 120, type: EXPENSE, accountId, categoryId, subcategoryId?}`:

1. `TransactionService.createTransaction` wczytuje konto z blokadą `SELECT … FOR UPDATE`
   i sprawdza członkostwo w grupie.
2. `validateCategory`: kategoria jest typu `EXPENSE`, podkategoria należy do kategorii, obie pasują
   do grupy konta.
3. `applyBalanceChange`: `delta = EXPENSE.signed(120) = −120`, nowe saldo = saldo − 120.
4. Zapis transakcji. Koniec transakcji bazy → zapis salda i zwolnienie blokady.

**Edycja** kwoty na 150: saldo zmienia się o `signed(150 − 120) = −30`.
**Usunięcie**: saldo zmienia się o `signed(−120) = +120`.

Edytować i usuwać może tylko autor albo właściciel grupy. Transakcji salda początkowego oraz części
spłaty kredytu nie można zmieniać tą drogą.

### 14.7. Przelew (także walutowy)

`POST /api/transfers {fromAccountId: 1 (PLN), toAccountId: 2 (EUR), amount: 430, exchangeRate: 0.2325}`

1. `TransferService.createTransfer`: oba konta różne, użytkownik w obu grupach, żadne nie jest
   kredytem ani nieruchomością.
2. `resolveRate`: różne waluty → kurs wymagany. `receivedAmount = 430 × 0.2325 = 99.98 EUR` (HALF_UP).
3. `AccountBalanceService.transfer(1, 2, 430, 99.98)`:
   - mapa zmian `{1: −430, 2: +99.98}`,
   - blokada kont w kolejności id (1, potem 2),
   - kontrola: konto 1 po zmianie ≥ 0, inaczej 422 „Not enough balance”,
   - zapis obu sald.
4. Zapis `Transfer`.

**Edycja przelewu** (`PATCH`) liczy w jednej mapie cofnięcie starego i zapis nowego, więc np. zmiana
kwoty z 430 na 450 sprawdza saldo na wyniku `−20`, a nie po pełnym cofnięciu i ponownym zdjęciu.
**Usunięcie** to przelew odwrotny `transfer(2, 1, 99.98, 430)`.

### 14.8. Saldo bieżące a saldo historyczne

- **Bieżące saldo** jest przechowywane w `accounts.balance` i zmieniane przy każdej operacji (szybkie
  odczyty: lista kont, pulpit, raport narastający).
- **Saldo na dowolny dzień** (`HistoricalBalanceService.calculate`) jest liczone od zera z transakcji
  i przelewów do tej daty, plus szacunek długu kredytów sprzed ich dodania.
- **Historia konta** (`AccountHistoryService`) liczy saldo otwarcia wstecz od bieżącego i saldo po
  każdej operacji do przodu.

Jeżeli suma historii nie zgadza się z saldem bieżącym, różnica pokaże się jako saldo otwarcia
historii — to dobry test spójności danych.

### 14.9. Kategorie w grupach

Od V19 kategoria należy do grupy. Konto też należy do grupy. Transakcja może użyć kategorii, jeżeli
`category.isUsableIn(account.getGroup())`: kategoria systemowa — zawsze, kategoria użytkownika —
tylko z tej samej grupy co konto. Lista kategorii (`findVisible`) to systemowe + kategorie wszystkich
grup użytkownika; frontend filtruje je do grupy wybranego konta (funkcja `usableIn`).

### 14.10. Płatność cykliczna

1. `POST /api/recurring {type: EXPENSE, amount: 59.99, frequency: MONTHLY, startDate: 2026-01-31, autoPost: true, …}`
   → `nextDate = 2026-01-31`.
2. Codziennie o 6:15 i przy starcie: `RecurringTransactionScheduler.processDue` →
   `findDueForAutoPost(dziś)` → dla każdej `autoPost(id, dziś)`.
3. `autoPost` księguje kolejne zaległe terminy: `createTransaction` (przez `TransactionService`,
   z pełnymi regułami) i `advance()`:
   31.01 → 28.02 → 31.03 → 30.04… (kotwica dnia 31 z `startDate`).
4. Po przekroczeniu `endDate` płatność staje się nieaktywna. Błąd (np. kategoria usunięta) →
   płatność dezaktywowana, wpis w logu.

Płatności bez `autoPost` czekają na użytkownika: „Zaksięguj” (`/post`, można zmienić kwotę) albo
„Pomiń” (`/skip`). Pulpit pokazuje zaległe (`overdue`) z `/upcoming`.

### 14.11. Budżet

`GET /api/budgets?month=11&year=2026`: dla każdej waluty budżetów jedno zapytanie
`sumExpensesByCategory` (wydatki z listopada w tej walucie, ze wszystkich grup użytkownika,
pogrupowane po kategorii). Dla budżetu 800 zł na „Jedzenie” i wydatków 690 zł:
`percent = 86.3`, `remaining = 110`, status `WARNING` (≥ 80%). Frontend po zapisaniu wydatku
sprawdza budżety (`checkBudgetAfterExpense`) i pokazuje ostrzeżenie.

### 14.12. Kredyt: założenie, rata, nadpłata, uzgodnienie

**Założenie** (`POST /api/loans`): kredyt 400 000 zł z 2023-05-10, na dziś zostało 371 250 zł.
Powstaje konto `LOAN` z saldem −371 250, rekord `Loan` i transakcja `LIABILITY_OPENING` 371 250
z datą `balanceDate`.

**Podpowiedź raty** (`GET …/payments/suggest`):
1. data = następny dzień raty,
2. dług na ten dzień, odsetki od daty ostatniej spłaty: `371 250 × 7.25 × 31 / 36500 = 2 285,99`,
3. przy dopłacie (np. stopa 2%) — odsetki po 2% i dopłata = różnica,
4. kapitał raty annuitetowej z pozostałej liczby rat.

**Zapis raty** (`POST …/payments {kind: INSTALLMENT, principalAmount: 812.40, interestAmount: 2285.99, payerAccountId}`):
1. `addDeltas`: płatnik `−(812.40 + 2285.99)`, kredyt `+812.40`,
2. `applyDeltas` blokuje oba konta, sprawdza, że płatnik ma środki, a kredyt nie przejdzie na plus,
3. `syncParts`: przelew 812,40 płatnik → kredyt („Hipoteka · rata · kapitał”), wydatek 2 285,99
   „Kredyty i pożyczki / Odsetki”, brak wydatku opłat (0).

**Nadpłata**: jak rata, ale z samym kapitałem (plus ewentualna prowizja) i strategią. Strategia
`REDUCE_INSTALLMENT` sprawia, że następna podpowiedź raty malejącej przeliczy część kapitałową od nowa.

**Uzgodnienie z bankiem** (`POST …/reconcile {outstanding: 371 300}`): aplikacja ma 371 250, bank 371 300.
Różnica +50 → wydatek 50 zł „Prowizje i opłaty” na koncie kredytu, saldo −371 300.

### 14.13. Nieruchomość

Konto `PROPERTY` zakłada się jak zwykłe konto (saldo początkowe = wartość). Nie przyjmuje przychodów,
wydatków ani przelewów. Zmiana wartości: `POST /api/accounts/{id}/value {value: 650000}` →
`ADJUSTMENT` na różnicę (np. +30 000 albo −15 000) w podkategorii „Wycena nieruchomości”.
W raportach liczy się do majątku netto, a „majątek płynny” ją pomija.

### 14.14. Raport miesięczny i majątek

Frontend na pulpicie i w raportach woła `/api/report/comprehensive` i `/api/report/balance-history`.
Serwis sumuje dane z grup użytkownika (albo jednej grupy z `groupId`). Przykład:
przychody 9 000, wydatki 6 200, przelew na oszczędności 1 500, kapitał raty 812,40 →
`monthlyBalance = 2 800`, `totalOutflow = 7 012,40`, `wealthBuilt = 1 500 + 812,40 = 2 312,40`.

### 14.15. Eksport

`GET /api/export/transactions?format=xlsx&from=2026-01-01&to=2026-11-30` → `ExportService.workbook`
→ `SimpleXlsxWriter` buduje ZIP z XML w pamięci → `byte[]` → kontroler ustawia `Content-Disposition:
attachment` → przeglądarka pobiera `budgetmanager-2026-11-29.xlsx`.

### 14.16. Usunięcie konta użytkownika

`DELETE /api/users/me` → pseudonimizacja (e-mail i imię zastąpione, losowe hasło, `enabled = false`),
własność grup przechodzi na innego aktywnego członka. Transakcje zostają (są potrzebne pozostałym
członkom grupy), ale zamiast imienia pokazują „DELETED”. Token przestaje działać, bo
`getAuthentication` odrzuca wyłączone konto.

## 15. Baza danych

### 15.1. Tabele i relacje

```
users ─┬─< user_user_group >─┬─ user_group ──< accounts ──< transactions >── categories ──< subcategory
       │                     │       │  owner_id─┘   │  │                        │ group_id      │ group_id
       │                     │       └─< groupInvitation │  └──< transfers (from/to)
       │                     └─< categories (group_id)    │
       ├─< budgets >── categories                         ├── loans (1:1) ──< loan_payments ──> transfers,
       ├─< recurring_transactions >── accounts, categories│                                    transactions
       └─< savings_goals >── accounts (opcjonalnie)
```

| Tabela | Klucze obce | Uwagi |
|---|---|---|
| `users` | – | `email` unikalny, `token_version` |
| `user_group` | `owner_id → users` | |
| `user_user_group` | `user_id`, `group_id` | członkostwo (wiele do wielu) |
| `accounts` | `group_id` | `balance` NOT NULL, `deleted_at`, `version` |
| `transactions` | `user_id`, `account_id`, `category_id`, `subcategory_id` (NULL) | indeksy po dacie, użytkowniku i koncie |
| `transfers` | `from_account_id`, `to_account_id`, `user_id` | `received_amount`, `exchange_rate` |
| `categories` | `group_id` (NULL = systemowa) | `system_key` unikalny |
| `subcategory` | `category_id`, `group_id` | `system_key` unikalny |
| `groupInvitation` | `group_id` | `token` unikalny |
| `budgets` | `user_id`, `category_id` | unikalne (user, category, currency) |
| `recurring_transactions` | `user_id`, `account_id`, `category_id`, `subcategory_id` | indeks (active, next_date) |
| `savings_goals` | `user_id`, `account_id` | |
| `loans` | `account_id` (unikalny), `default_payment_account_id` | ograniczenia `CHECK` na dzień raty, okres, kwotę, stopy |
| `loan_payments` | `loan_id`, `payer_account_id`, `transfer_id`, `interest_transaction_id`, `fee_transaction_id`, `user_id` | `CHECK`: kwoty ≥ 0, dopłata ≤ odsetki, suma > 0 |
| `flyway_schema_history` | – | tabela Flyway z listą wykonanych migracji i ich sumami kontrolnymi |

Typy pieniężne: `DECIMAL(38,2)`; kurs `DECIMAL(30,12)`; stopy `DECIMAL(7,4)`.

### 15.2. Migracje — szczegóły wybranych

Lista wszystkich wersji jest w README. Kilka ciekawszych:

- **V10** — pseudonimizacja istniejących danych: kolumny `created_by`/`updated_by` we wszystkich
  tabelach zamienia z e-maila na id użytkownika; dla dawniej usuniętych kont wyciąga oryginalny
  e-mail z wzorca `Deleted…` (`SUBSTRING(email, 45)`).
- **V15** — wprowadza `system_key`, dzięki czemu kod szuka kategorii systemowych po kluczu, a nie po
  nazwie (nazwę można zmienić lub przetłumaczyć). Tworzy kategorię „Kredyty i pożyczki”.
- **V19** — największa migracja danych: każda kategoria użytkownika trafia do grupy, w której była
  używana (transakcje, płatności cykliczne, budżety); jeżeli używało jej kilka grup, każda dostaje
  własną kopię (kolumna pomocnicza `v19_from`), a transakcje są przepinane na kopię właściwej grupy.
  Nieużywane kategorie dostaje każda grupa, żeby nikt nic nie stracił. Usuwa stary unikalny indeks
  na samej nazwie przez dynamiczny SQL (`PREPARE … EXECUTE`), bo jego nazwa była wygenerowana.
- **V20** — wyznacza właściciela istniejących grup (twórca z `created_by`, w razie braku członek
  z najniższym id) i zaostrza `NOT NULL` dla salda i typu konta.

## 16. Frontend (`index.html`)

Cały interfejs to jeden plik (≈2 700 linii) z HTML, CSS i JavaScript bez frameworka. Jedyna
zewnętrzna biblioteka to **Chart.js 4.4** (z CDN) do wykresów. Plik jest serwowany przez Spring Boot
z `static/` pod adresem `/`.

**Stan i konfiguracja**
- obiekt `S` trzyma stan: zalogowany użytkownik, konta, kategorie, bieżący widok, waluta, alerty budżetów,
- `store` — bezpieczne opakowanie `localStorage`/`sessionStorage` (token w `sessionStorage` jako `bm_token`,
  ustawienia w `localStorage`),
- `defaultApi()` — adres API: pusty (ten sam serwer), a gdy strona jest otwarta z pliku albo z Live
  Servera (porty 5500/5173/3000) — `http://localhost:8080`.

**Komunikacja z backendem**
- `api(method, path, body)` — jedno miejsce wszystkich wywołań: dodaje `Authorization: Bearer`,
  serializuje JSON, na 401 wylogowuje, na błędzie wyciąga `message` z `ApiError` i tłumaczy go
  (`translateError` z tablicą `ERR_PL` wyrażeń regularnych → polskie komunikaty),
- `qs(obj)` — buduje query string z pominięciem pustych wartości.

**Nawigacja** — tablica `VIEWS` (Pulpit, Transakcje, Przelewy, Konta, Budżety, Płatności cykliczne,
Cele oszczędnościowe, Kredyty, Raporty, Kategorie, Grupy, Profil). `go(view)` ustawia `#hash` w adresie,
rysuje menu i wywołuje funkcję widoku `viewXxx()`.

**Widoki i okna** (najważniejsze funkcje)

| Obszar | Funkcje |
|---|---|
| Pulpit | `viewDashboard`, `cashflowChart`, `donutChart`, `drillDonut`, `monthlySeries` |
| Transakcje | `viewTransactions`, `loadTx`, `drawTx`, `txModal`, `deleteTx`, `afterTxChange` |
| Przelewy | `viewTransfers`, `loadTr`, `transferModal`, `deleteTransfer` |
| Konta | `viewAccounts`, `accRow`, `accountModal`, `propertyValueModal`, `adjustModal`, `archiveAccount`, `unarchiveAccount`, `deleteAccount`, `accountHistoryModal` |
| Raporty | `viewReports`, `repOverview`, `repFlow` (diagram Sankey `sankeySvg`), `repTrends`, `repCompare`, `repTop` |
| Kategorie | `viewCategories`, `catModal`, `subModal`, `deleteCat`, `deleteSub` |
| Grupy | `viewGroups`, `groupModal`, `inviteModal`, `joinModal`, `onboardingModal` (pierwsze uruchomienie) |
| Budżety | `viewBudgets`, `budgetRow`, `budgetModal`, `refreshBudgetAlerts`, `checkBudgetAfterExpense` |
| Płatności cykliczne | `viewRecurring`, `recurringModal`, `recurringFromTx`, `postRecurring`, `skipRecurring`, `toggleRecurring` |
| Cele | `viewGoals`, `goalCard`, `ringSvg`, `goalModal`, `contributeModal` |
| Kredyty | `viewLoans`, `loanCard`, `loanModal`, `loanPaymentModal`, `loanPaymentsModal`, `loanReconcileModal` |
| Profil i eksport | `viewProfile`, `exportModal`, `downloadFile` |

**Pomocnicze** — formatowanie (`fmtMoney`, `fmtCompact`, `fmtDate`), daty (`parseDate`, `isoLocal`,
`monthRange`), kolory (`hexA`, `mixHex`, `avatarColor`), uprawnienia w UI (`isGroupOwner`,
`canChangeEntry` — ukrywa przyciski, których backend i tak by nie przepuścił), zakres danych
(`scopeParams`, `scopeSelect` — wybór „wszystkie grupy / grupa / tylko moje”), motyw jasny/ciemny
(`applyTheme`), okna (`openModal`, `confirmBox`, `toast`).

## 17. Testy

| Klasa | Rodzaj | Co sprawdza |
|---|---|---|
| `AuthServiceTest` | jednostkowy (Mockito) | `register` zapisuje użytkownika przy wolnym e-mailu; rzuca wyjątek przy zajętym |
| `AuthControllerTest` | `@WebMvcTest` + MockMvc, serwis jako `@MockitoBean` | `POST /api/auth/register` → 201 |
| `TransactionServiceTest` | jednostkowy (Mockito) | brak dostępu do konta obcej grupy; wydatek zmienia saldo także na koncie „nie do wydania”; usunięcie wydatku przywraca saldo |
| `BudgetManagerApplicationTests` | `@SpringBootTest` | czy kontekst się podnosi (wymaga bazy i zmiennych środowiskowych) |

Uruchomienie: `./mvnw test`.



## 18. Uwagi o jakości kodu (code review)

### 18.1. Co jest zrobione dobrze

- **Pieniądze jako `BigDecimal`** wszędzie, z jawnym zaokrąglaniem `HALF_UP` i skalą 2. Żadnych
  `double` w kwotach (poza szacunkiem udziału spłaty kredytu, gdzie precyzja nie jest krytyczna).
- **Spójność sald przy współbieżności**: blokady pesymistyczne `FOR UPDATE`, blokowanie w stałej
  kolejności id (ochrona przed zakleszczeniem), `@Version` na koncie, zasada „najpierw sprawdź
  wszystkie zmiany, potem zapisz” w `AccountBalanceService.checkAndApply`.
- **Edycja jako jedna zmiana netto** (`replaceTransfer`, `LoanPaymentService.update`) — reguły salda
  są sprawdzane na wyniku końcowym, więc nie ma fałszywych „brak środków” przy edycji.
- **Bezpieczne wylogowanie mimo bezstanowego JWT** dzięki `token_version`.
- **Konfiguracja bez sekretów w repozytorium**, walidacja CORS odrzucająca `*`, Swagger tylko w dev,
  błędy bez stack trace, limit prób logowania na e-mail i IP.
- **Kontrola dostępu w warstwie serwisów** (nie tylko w UI), z rozróżnieniem członek / autor / właściciel grupy.
- **Ochrona przed CSV injection** w eksporcie i escapowanie znaków `LIKE` w wyszukiwarce.
- **Pseudonimizacja** zamiast twardego usuwania użytkownika i audyt po id zamiast e-maila.
- **Flyway + `ddl-auto=validate`** — schemat zmieniają tylko wersjonowane migracje, a migracje danych
  (V10, V19, V20) są przemyślane i zachowują dane użytkowników.
- **Kategorie systemowe po kluczu** (`system_key`), a nie po nazwie.
- **Jeden format błędów** (`ApiError`) dla wszystkich przypadków, łącznie z 401 z filtra bezpieczeństwa.
- **Własny lekki generator XLSX** zamiast ciężkiej biblioteki.
- **Czytelne nazwy i komentarze** po polsku w miejscach, gdzie logika jest nieoczywista (kredyty, migracje).

### 18.2. Błędy do poprawienia (priorytet wysoki)

**1. Eksport pada dla transakcji bez podkategorii.**
`ExportService.transactionsCsv` (linia 54) i `workbook` (linia 73) wołają
`t.getSubcategory().getName()`, a od migracji V13 podkategoria jest opcjonalna. Jedna taka transakcja
w zakresie eksportu daje `NullPointerException` → 500. W klasie jest już gotowa, nieużywana metoda
`subcategoryName(t)` — wystarczy jej użyć w obu miejscach.

**2. Raporty przy kilku walutach.**
- `HistoricalBalanceService.calculate` rzuca `IllegalStateException`, gdy niezerowe salda są w różnych
  walutach. Ponieważ `getCumulativeReport`, `getComprehensiveReport` i `getBalanceHistory` zawsze ją
  wołają, użytkownik z kontem w PLN i w EUR (oba z saldem) dostaje 400 zamiast raportu.
- `sumByTypeBetween`, `getTotalBalance` i podobne zapytania sumują kwoty **bez podziału na waluty**
  (100 EUR + 100 PLN = 200). Raport miesięczny pokaże wtedy zmieszane liczby.

  Propozycja: dodać parametr `currency` do raportów (frontend i tak ma wybór waluty `S.currency`)
  i filtrować zapytania po `UPPER(account.currency)`, tak jak już robi `sumExpensesByCategory` w budżetach.

### 18.3. Niespójności (priorytet średni)

**3. CORS nie zezwala na `PUT`.** `SecurityConfig.corsConfigurationSource` (linia 111) dopuszcza
GET/POST/PATCH/DELETE/OPTIONS, a `LoanController.updatePayment` to `@PutMapping`. Gdy frontend działa
z innego adresu (Live Server na porcie 5500 w profilu dev), edycja spłaty kredytu zostanie zablokowana
przez przeglądarkę. W Dockerze i przy serwowaniu z `/` nie ma problemu (ten sam origin). Rozwiązanie:
dodać `"PUT"` albo zmienić endpoint na `PATCH`, jak wszystkie inne edycje.

**4. Konto bez salda początkowego.** `Account.prePersist()` ma pusty warunek
`if (this.balance == null){}`. Gdy ktoś wywoła API bez `initialBalance`, saldo zostanie `null`,
a od V20 kolumna jest `NOT NULL` → błąd bazy → 409 z mylącym komunikatem „This item is in use”.
Frontend zawsze wysyła liczbę, więc w aplikacji tego nie widać. Poprawka:
`if (balance == null) balance = BigDecimal.ZERO;`.

**5. Mapowanie podkategorii w płatności cyklicznej.** `RecurringTransaction.subcategory` ma
`optional = false` i `nullable = false`, choć od V13 kolumna przyjmuje `NULL`, a serwis zapisuje `null`.
Działa, bo Hibernate przy obecności Bean Validation nie sprawdza nullowalności sam, ale mapowanie
wprowadza w błąd i może zmienić sposób łączenia tabel w zapytaniach. Zmienić na `@ManyToOne(fetch = LAZY)`
+ `@JoinColumn(name = "subcategory_id")`, jak w `Transaction`.

**6. Ujemne saldo: wydatek tak, przelew nie.** `TransactionService.applyBalanceChange` pozwala zejść
poniżej zera wydatkiem (dla zwykłych kont), a `AccountBalanceService.checkBalanceAfter` blokuje to samo
przy przelewie i spłacie kredytu. Jeżeli to celowe (wydatek kartą kredytową na koncie bieżącym),
warto to zapisać w komentarzu; jeżeli nie — użyć tej samej reguły.

**7. Eksport przelewów ignoruje grupę.** `ExportService.findTransfers` bierze tylko przelewy autora
(`findByUserId`), nawet gdy podano `groupId`, podczas gdy transakcje są eksportowane dla całej grupy.
Arkusz „Przelewy” jest wtedy niepełny. Można użyć `TransferRepository.findVisible`.

**8. Znak salda początkowego długu w eksporcie.** `ExportService.signed` odwraca znak tylko dla
`EXPENSE`; `LIABILITY_OPENING` trafia do pliku z plusem. Lepiej użyć `t.signedAmount()`.

**9. `open-in-view=true`.** Mappery doczytują leniwe relacje już po wyjściu z serwisu (np.
`AccountMapper` → `group.getUsers()`), co działa tylko dzięki otwartej sesji i łatwo prowadzi do
problemu N+1 (osobne zapytanie dla każdego wiersza). Docelowo: `open-in-view=false`, mapowanie
w serwisie (w transakcji) i `JOIN FETCH`/`@EntityGraph` tam, gdzie relacje są potrzebne.

**10. Różne sposoby ustalania zalogowanego użytkownika.** Część kontrolerów przekazuje
`CustomUserDetails.getId()`, część e-mail z `UserDetails` (serwis szuka po e-mailu), a część nic
(serwis woła `userService.getCurrentUser()` i czyta `SecurityContextHolder`). Ujednolicenie na
`@AuthenticationPrincipal CustomUserDetails` + przekazywanie `userId` do serwisów upraszcza testy
(nie trzeba ustawiać kontekstu bezpieczeństwa) i usuwa zbędne zapytania po e-mailu.

**11. Porównanie użytkowników przez `contains`.** `TransferService.validateUserOwnsAccount` używa
`getUsers().contains(user)`. Encje nie mają `equals`/`hashCode`, więc działa to tylko dlatego, że
w jednej sesji Hibernate ten sam wiersz to ten sam obiekt. Bezpieczniej porównywać po id, jak w innych
miejscach (`anyMatch(u -> u.getId().equals(userId))`).

### 18.4. Porządki (priorytet niski)

- **Martwy kod i literówki**: nieużywane pola `AccountController.userService`,
  `SecurityConfig.userDetailsService`/`jwtAutheticationEntryPoint` (literówka „Authetication”),
  nieużywane `UserGroupService.ensureUserIsMember` i `ExportService.subcategoryName`; nazwa
  `getAllSubcateries` (literówka); `theoreticalNetIncome` ustawiane dwa razy w `ReportService`.
- **`@Transactional` w kontrolerze** (`ReportController.getMonthlyReport`) — transakcje powinny być
  tylko w serwisach (serwis i tak ma `readOnly`).
- **Stary frontend** `index-stary.html` jest w `static/` i ma publiczny dostęp w `SecurityConfig`.
  Jeżeli nie jest potrzebny, usunąć plik i wpis.
- **Powielone metody pomocnicze**: `blankToNull`, `money`/`scale`, sprawdzanie konta
  (`accessibleAccount` w dwóch serwisach, `paymentAccount`/`payerAccount` identyczne w `LoanService`
  i `LoanPaymentService`). `CategoryService.groupIds` jest używane przez pięć innych serwisów —
  naturalnym miejscem byłby `UserGroupService` albo osobna klasa pomocnicza.
- **Wiele klas „nie znaleziono”** (`AccountException`, `CategoryException`, `TransactionException`…)
  robi to samo co `ResourceNotFoundException`; można je stopniowo zastąpić jedną klasą.
  `InsufficientFundsException` dziedziczy po `IllegalArgumentException`, choć ma inny kod (422) — lepiej
  po `RuntimeException`, żeby kolejność handlerów nie miała znaczenia.
- **Status budżetu jako tekst** (`"OK"`, `"WARNING"`, `"EXCEEDED"`) — enum byłby bezpieczniejszy.
- **jjwt 0.11.5** używa przestarzałego API (`setSubject`, `parserBuilder`). Wersja 0.12 ma nowe
  metody (`subject()`, `parser().verifyWith()`). Przy okazji token jest parsowany dwa razy
  (`validateToken`, potem `getAuthentication`) — można parsować raz.
- **Limit logowań w pamięci** (`LoginAttemptService`) zeruje się po restarcie i nie działa przy kilku
  instancjach aplikacji. Dla jednej instancji domowej jest wystarczający.
- **Zaproszenia**: brak listy wysłanych zaproszeń i możliwości ich odwołania; tabela
  `groupInvitation` ma nazwę w stylu camelCase, inną niż pozostałe (`snake_case`).
- **Relacje EAGER w `Transfer`** (`@ManyToOne` bez `fetch = LAZY`) — każdy przelew doczytuje oba
  konta i autora, także gdy nie są potrzebne. Pole `Transfer.amount` nie ma `precision`/`scale`
  w mapowaniu.
- **Migracje V1–V12** zawierają nazwę schematu (`BudgetManager.` / `budgetmanager.`) w różnej
  wielkości liter. Nie zmieniaj ich (sumy kontrolne Flyway), ale nowe migracje pisz bez nazwy schematu.
- **`start.command`** tworzy `.env` tylko, gdy pliku nie ma. Jeśli `.env` istnieje (np. z IntelliJ),
  a brakuje w nim `MYSQL_ROOT_PASSWORD`, start się nie uda. Wersja skryptu, która dopisuje brakujące
  klucze, jest w `uruchamianie/KROK-PO-KROKU.md`.

### 18.5. Testy — co dodać w pierwszej kolejności

Obecne testy pokrywają rejestrację i trzy przypadki transakcji. Największą wartość dałyby:

1. **`LoanCalculator`** — czysta matematyka bez bazy: rata annuitetowa, malejąca, odsetki dzienne,
   dopłata, `estimatedOutstanding`. Łatwe testy jednostkowe z przykładami z harmonogramu banku.
2. **`AccountBalanceService`** — brak środków, nadpłata ponad dług, edycja przelewu netto, konto
   w archiwum.
3. **`RecurrenceFrequency.next`** — kotwica dnia 31, luty, rok przestępny.
4. **`TransferService`** — kurs walut i zaokrąglenia, uprawnienia autora i właściciela.
5. **Testy integracyjne z prawdziwym MySQL** (Testcontainers) — uruchomią wszystkie migracje od V1
   i sprawdzą `ddl-auto=validate`, a `contextLoads` przestanie wymagać lokalnej bazy.

### 18.6. Podsumowanie

Kod jest dojrzały jak na projekt domowy: warstwy są rozdzielone, reguły biznesowe siedzą w serwisach,
salda są chronione przed wyścigami, a bezpieczeństwo jest przemyślane (wersjonowanie tokenów, limit
logowań, brak sekretów w repozytorium). Najpilniejsze są dwie poprawki: **eksport przy transakcjach
bez podkategorii** i **raporty przy kontach w kilku walutach**. Pozostałe uwagi to głównie
ujednolicenie stylu i porządki, które ułatwią dalszy rozwój i pisanie testów.



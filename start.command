#!/bin/bash
# BudgetManager - start (macOS / Linux). Dwuklik w Finderze albo ./start.command w terminalu.
cd "$(dirname "$0")" || exit 1

pauza() { echo; read -r -p "Naciśnij Enter, aby zamknąć okno..." _; }

echo "=== BudgetManager: start ==="

# 1. Docker zainstalowany?
if ! command -v docker >/dev/null 2>&1; then
  echo "Brak Dockera. Zainstaluj Docker Desktop: https://www.docker.com/products/docker-desktop/"
  pauza; exit 1
fi

# 2. Docker włączony? Jeśli nie - włącz i poczekaj.
if ! docker info >/dev/null 2>&1; then
  echo "Uruchamiam Docker Desktop..."
  open -a Docker 2>/dev/null
  for i in $(seq 1 60); do
    docker info >/dev/null 2>&1 && break
    sleep 2
  done
  if ! docker info >/dev/null 2>&1; then
    echo "Docker Desktop nie wystartował. Włącz go ręcznie i spróbuj ponownie."
    pauza; exit 1
  fi
fi

# 3. Pierwszy start: utwórz .env z losowymi hasłami
if [ ! -f .env ]; then
  echo "Pierwsze uruchomienie: tworzę plik .env z losowymi hasłami..."
  {
    echo "DB_PASSWORD=$(openssl rand -hex 16)"
    echo "MYSQL_ROOT_PASSWORD=$(openssl rand -hex 16)"
    echo "JWT_SECRET=$(openssl rand -hex 32)"
    echo "JWT_EXPIRATION=86400000"
    echo "APP_PORT=8080"
  } > .env
  chmod 600 .env
fi

PORT=$(grep -E '^APP_PORT=' .env | cut -d= -f2)
PORT=${PORT:-8080}

# 4. Zbuduj i uruchom (pierwszy raz kilka minut, potem kilka sekund)
echo "Uruchamiam aplikację i bazę (pierwszy raz może to potrwać kilka minut)..."
if ! docker compose up -d --build; then
  echo "Nie udało się uruchomić. Szczegóły: docker compose logs"
  pauza; exit 1
fi

# 5. Poczekaj, aż aplikacja odpowie, i otwórz przeglądarkę
echo -n "Czekam na aplikację"
for i in $(seq 1 90); do
  if curl -fs -o /dev/null "http://localhost:${PORT}/"; then
    echo; echo "Gotowe: http://localhost:${PORT}"
    open "http://localhost:${PORT}" 2>/dev/null || xdg-open "http://localhost:${PORT}" 2>/dev/null
    exit 0
  fi
  echo -n "."; sleep 2
done
echo; echo "Aplikacja nie odpowiada po 3 minutach. Ostatnie logi:"
docker compose logs --tail=40 app
pauza; exit 1
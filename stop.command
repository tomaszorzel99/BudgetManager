#!/bin/bash
# BudgetManager - zatrzymanie. Dane w bazie zostają.
cd "$(dirname "$0")" || exit 1
docker compose stop && echo "Zatrzymano. Dane są zachowane."
echo; read -r -p "Naciśnij Enter, aby zamknąć okno..." _
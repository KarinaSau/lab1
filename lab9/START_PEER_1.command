#!/bin/bash
cd "$(dirname "$0")" || exit 1
printf '\n=== ЛР9: Вузол 1, порт 5001 ===\n'
if ! command -v javac >/dev/null 2>&1; then
 echo 'Не знайдено Java JDK. Встанови JDK 17+ і повтори запуск.'
 read -p 'Натисни Enter, щоб закрити...'; exit 1
fi
mkdir -p out
if ! javac -encoding UTF-8 -d out src/Main.java; then
 read -p 'Помилка компіляції. Натисни Enter...'; exit 1
fi
java -cp out Main 5001 peer1
read -p 'Натисни Enter, щоб закрити...'

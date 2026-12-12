@echo off
chcp 65001 >nul
rem Version 17: the Nika voices go to the release "voices" of the updates repository; the phones download them from there.
setlocal
set "BASE=%~dp0"
cd /d "%BASE%"
set "PATH=%ProgramFiles%\GitHub CLI;%PATH%"
set "LOG=%BASE%holosy-log.txt"
echo Nika voices upload > "%LOG%"
set NOPAUSE=%1
set ERR=0

where gh >nul 2>nul
if errorlevel 1 (
  echo Немає програми GitHub. Спочатку запустіть push-to-github.bat.
  goto fin
)
gh auth status >nul 2>nul
if errorlevel 1 (
  echo ВХІД В GITHUB: натисніть Enter тут, у браузері Control V, Enter, Authorize.
  gh auth login --hostname github.com --git-protocol https --web --clipboard
)
set OWNER=
for /f %%a in ('gh api user --jq .login') do set OWNER=%%a
set UPD=%OWNER%/NikaTTS-updates
gh repo view %UPD% >nul 2>nul
if errorlevel 1 (
  gh repo create %UPD% --public --add-readme --description "Nika TTS updates" >> "%LOG%" 2>&1
  timeout /t 3 /nobreak >nul
)
gh release view voices --repo %UPD% >> "%LOG%" 2>&1
if errorlevel 1 (
  gh release create voices --repo %UPD% --title "voices" --notes "Nika voices" --latest=false >> "%LOG%" 2>&1
)
echo Шукаю голоси «Ніка» на комп'ютері.
call :one uk Український
call :one ru Російський
call :one en Англійський
call :one multi Мультимовний
if "%ERR%"=="1" (
  copy /y "%LOG%" "%BASE%error.txt" >nul
  clip < "%BASE%error.txt"
  powershell -c "[console]::beep(400,800)"
  echo ПОМИЛКА під час відправки голосу. Текст скопійовано, вставте його Claude.
) else (
  echo Голоси перевірено. Телефон завантажить їх кнопкою голосу мови в Ніка TTS.
)
:fin
if /i not "%NOPAUSE%"=="nopause" pause
endlocal
exit /b

:one
set F=
echo %2 голос: шукаю. Якщо його немає в звичних місцях, перегляну всі диски, це може тривати кілька хвилин.
for /f "delims=" %%p in ('powershell -NoProfile -ExecutionPolicy Bypass -File "%BASE%znayty-holos.ps1" -Lang %1 -Base "%BASE%."') do set "F=%%p"
if not defined F (
  echo %2 голос: файла nika-%1.onnx разом з nika-%1.onnx.json на комп'ютері немає, пропускаю.
  echo %1 not found >> "%LOG%"
  exit /b
)
echo %1 file: %F% >> "%LOG%"
set SZ=
for %%z in ("%F%") do set SZ=%%~zz
set HAVE=
for /f %%s in ('gh release view voices --repo %UPD% --json assets --jq ".assets[] | select(.name==\"nika-%1.onnx\") | .size" 2^>nul') do set HAVE=%%s
if "%HAVE%"=="%SZ%" (
  echo %2 голос: вже є в репозиторії оновлень.
  exit /b
)
echo %2 голос: відправляю, приблизно 60 МБ, зачекайте.
gh release upload voices "%F%" "%F%.json" --repo %UPD% --clobber >> "%LOG%" 2>&1
if errorlevel 1 (
  set ERR=1
  echo %2 голос: НЕ відправлено.
  exit /b
)
echo %2 голос: відправлено.
exit /b

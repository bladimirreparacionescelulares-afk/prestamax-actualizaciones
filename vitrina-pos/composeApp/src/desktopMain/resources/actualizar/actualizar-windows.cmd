@echo off
rem Vitrina POS: instala la actualizacion sin pasos y vuelve a abrir la app.
rem La arranca la app con las variables VITRINA_* (asi las carpetas con espacios o acentos no se rompen):
rem   VITRINA_PID  la app que se esta cerrando     VITRINA_MSI  el instalador bajado
rem   VITRINA_DIR  la carpeta donde esta instalada VITRINA_EXE  la app para volver a abrirla
rem   VITRINA_RES  donde se anota el resultado     VITRINA_LOG  el registro de Windows Installer
rem 1) Espera a que la app se cierre (hasta 90 s). 2) Instala con una barrita, sin "Siguiente", en la misma carpeta.
rem 3) Anota el codigo de msiexec (0 = instalada, 1602 = cancelada...). 4) Abre la app: la nueva, o la de antes si no se instalo.
setlocal
set N=0
:espera
if "%VITRINA_PID%"=="" goto instalar
tasklist /FI "PID eq %VITRINA_PID%" /NH 2>nul | find " %VITRINA_PID% " >nul
if errorlevel 1 goto instalar
set /a N+=1
if %N% GEQ 90 goto instalar
ping -n 2 127.0.0.1 >nul
goto espera
:instalar
if "%VITRINA_DIR%"=="" goto sincarpeta
start "" /wait msiexec /i "%VITRINA_MSI%" /passive /norestart INSTALLDIR="%VITRINA_DIR%" /l*v "%VITRINA_LOG%"
goto anotar
:sincarpeta
start "" /wait msiexec /i "%VITRINA_MSI%" /passive /norestart /l*v "%VITRINA_LOG%"
:anotar
set CODE=%errorlevel%
>"%VITRINA_RES%" echo %CODE%
if "%VITRINA_NO_ABRIR%"=="1" exit /b 0
if exist "%VITRINA_EXE%" start "" "%VITRINA_EXE%"
exit /b 0

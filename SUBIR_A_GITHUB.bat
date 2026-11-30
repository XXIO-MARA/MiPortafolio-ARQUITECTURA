@echo off
title Subir Cambios a GitHub y Render
echo ===================================================================
echo   ENVIANDO CAMBIOS A GITHUB (XXIO-MARA / MiPortafolio)
echo   Y DESPLEGANDO AUTOMATICAMENTE EN RENDER...
echo ===================================================================
cd /d "C:\Users\USUARIO\Documents\ARQUITECTURA DE SOTWARE\MiPortafolio-ARQUITECTURA-master"
echo.
git status
echo.
echo Subiendo commit a GitHub (rama master)...
git push origin master
if %ERRORLEVEL% EQU 0 (
    echo.
    echo ===================================================================
    echo   [EXITO] Cambios enviados a GitHub con exito!
    echo   Render detectara el commit y actualizara el portafolio en vivo.
    echo ===================================================================
) else (
    echo.
    echo ===================================================================
    echo   [AVISO] Si te solicita inicio de sesion, completa la autorizacion
    echo   en la ventana emergente del navegador.
    echo ===================================================================
)
echo.
pause

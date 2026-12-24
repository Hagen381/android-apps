package com.molloy.navi;

interface INaviService {
    // Pflicht für Shizuku-UserServices: Aufräumen beim Beenden
    void destroy() = 16777114;
    String start(String apkPath) = 1;
    void stop() = 2;
    String status() = 3;
    // Schnellziel hinterlegen (nur die eigene App ruft das auf)
    void ziel(int nr, String ziel) = 4;
}

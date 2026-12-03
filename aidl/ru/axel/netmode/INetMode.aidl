package ru.axel.netmode;

interface INetMode {
    void destroy() = 16777114; // reserved by Shizuku server
    String run(String command) = 2;
}

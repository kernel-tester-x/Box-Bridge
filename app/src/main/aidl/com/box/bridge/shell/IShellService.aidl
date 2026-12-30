package com.box.bridge.shell;

interface IShellService {
    void destroy() = 16777114;
    String exec(String command, int timeoutSeconds) = 1;
}

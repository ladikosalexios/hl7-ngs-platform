package com.hl7ngs.gateway.mllp;

import ca.uhn.hl7v2.util.StandardSocketFactory;
import java.io.IOException;
import java.net.ServerSocket;

public class TrackingSocketFactory extends StandardSocketFactory {

    private volatile ServerSocket lastServerSocket;

    @Override
    public ServerSocket createServerSocket() throws IOException {
        ServerSocket serverSocket = super.createServerSocket();
        this.lastServerSocket = serverSocket;
        return serverSocket;
    }

    public int getBoundPort() {
        ServerSocket socket = this.lastServerSocket;
        return (socket != null && socket.isBound()) ? socket.getLocalPort() : -1;
    }
}

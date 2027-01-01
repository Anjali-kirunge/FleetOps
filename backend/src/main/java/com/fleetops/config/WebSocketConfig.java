package com.fleetops.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final FleetOpsProperties properties;

    public WebSocketConfig(FleetOpsProperties properties) {
        this.properties = properties;
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic");
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        String[] origins = properties.getCors().getAllowedOrigins().stream()
                .map(s -> s.trim().replaceAll("/+$", ""))
                .filter(s -> !s.isEmpty())
                .toArray(String[]::new);
        // Native WebSocket endpoint for standard STOMP clients
        registry.addEndpoint("/ws")
                .setAllowedOriginPatterns(origins.length > 0 ? origins : new String[]{"*"});
        // SockJS fallback for restricted browser networks
        registry.addEndpoint("/ws-sockjs")
                .setAllowedOriginPatterns(origins.length > 0 ? origins : new String[]{"*"})
                .withSockJS();
    }
}

package com.fooddelivery.service.routing;

public class RoutingUnavailableException extends RuntimeException {
    public RoutingUnavailableException(String message) { super(message); }
    public RoutingUnavailableException(String message, Throwable cause) { super(message, cause); }
}

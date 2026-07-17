package gateway.grpc;

// The auction cluster could not be reached (or errored) over gRPC.
// The API layer maps this to 503 Service Unavailable.
public class BackendUnavailableException extends RuntimeException {
    public BackendUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}

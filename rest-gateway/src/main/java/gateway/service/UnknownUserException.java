package gateway.service;

// The cluster doesn't know the user who tried to open an auction. The API layer maps this to 404.
public class UnknownUserException extends RuntimeException {
    public UnknownUserException() {
        super("No user with that id");
    }
}

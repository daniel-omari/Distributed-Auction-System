package replica;

import java.io.Serializable;

/**
 * A replica's answer to the leader. On a refusal, {@code term} tells an old leader it has
 * been replaced, and {@code lastCommitted} tells the current one where to resend from.
 */
public record AppendResult(boolean ok, long term, long lastCommitted) implements Serializable {
}

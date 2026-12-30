package io.github.haradasn.tenko;

/** GitHub から読めなかったとき。メッセージはそのまま利用者に見せる。 */
public class GitHubException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public GitHubException(String message) {
        super(message);
    }

    public GitHubException(String message, Throwable cause) {
        super(message, cause);
    }
}

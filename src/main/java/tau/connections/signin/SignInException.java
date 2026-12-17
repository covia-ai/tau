package tau.connections.signin;

/**
 * Why a sign-in or a refresh stopped, as one of a few kinds the screen words
 * on its own. The message never carries a token, a code, a client secret or
 * an address with a query: only the kind and, at most, the provider's short
 * error code.
 */
public final class SignInException extends Exception {

	private static final long serialVersionUID = 1L;

	/** The kinds of failure, each with its own words on the card. */
	public enum Failure {
		/** No callback came back in time: the browser was closed, or the owner walked away. */
		TIMED_OUT,
		/** The owner pressed Cancel or Deny at the provider. */
		ACCESS_DENIED,
		/** The provider doesn't accept the client: a wrong client ID or secret, or a registration it dropped. */
		CLIENT_REJECTED,
		/** Something reached Tau's sign-in address, but not a sign-in it started (no code, or the wrong state). */
		BAD_REDIRECT,
		/** The owner stopped the sign-in in Tau. */
		CANCELLED,
		/** The server offers no sign-in Tau can use (no metadata, no PKCE, not https). */
		NOT_SUPPORTED,
		/** The provider has no automatic registration and no client ID was given. */
		NEEDS_CLIENT,
		/** The provider took back the sign-in: the refresh token was revoked or expired. */
		SIGNED_OUT,
		/** No answer: offline, or the name didn't resolve. */
		UNREACHABLE,
		/** Any other answer Tau couldn't use. */
		PROVIDER_ERROR
	}

	private final Failure failure;

	public SignInException(Failure failure, String detail) {
		super(failure + (detail == null ? "" : ": " + detail));
		this.failure = failure;
	}

	public SignInException(Failure failure) {
		this(failure, null);
	}

	public Failure failure() {
		return failure;
	}

	/** Whether the owner must sign in again, rather than wait for a retry. */
	public boolean needsSignIn() {
		return failure == Failure.SIGNED_OUT || failure == Failure.CLIENT_REJECTED;
	}

	/** What happened, in words for the card, naming the provider. */
	public static String words(Failure f, String provider) {
		return switch (f) {
			case TIMED_OUT -> "The sign-in didn't finish. The browser may have been closed, or it took too long.";
			case ACCESS_DENIED -> provider + " said no: access wasn't allowed. Sign in again and choose Allow.";
			case CLIENT_REJECTED -> provider + " no longer accepts Tau's sign-in. Sign in again; if it keeps happening, check the client ID and secret you gave.";
			case BAD_REDIRECT -> "The sign-in didn't come back to Tau properly, so Tau ignored it. Sign in again.";
			case CANCELLED -> "Sign-in stopped.";
			case NOT_SUPPORTED -> provider + " doesn't offer a sign-in Tau can use yet.";
			case NEEDS_CLIENT -> provider + " needs a client ID of your own before you can sign in.";
			case SIGNED_OUT -> provider + " ended the sign-in. Sign in again to keep using it.";
			case UNREACHABLE -> "Couldn't reach " + provider + ". Check your internet connection and try again.";
			case PROVIDER_ERROR -> provider + " answered in a way Tau couldn't use. Try again in a moment.";
		};
	}
}

import { useState, type FormEvent } from "react";
import { ApiError } from "../api/stockApi";
import { register, signIn, type AuthSession } from "../api/authApi";
import "./login.css";

export default function LoginPage({ onAuthenticated }: { onAuthenticated: (session: AuthSession) => void }) {
  const [creating, setCreating] = useState(false);
  const [fullName, setFullName] = useState("");
  const [storeName, setStoreName] = useState("");
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [currency, setCurrency] = useState("INR");
  const [timezone, setTimezone] = useState("Asia/Kolkata");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (busy) return;
    setBusy(true);
    setError("");
    try {
      const session = creating
        ? await register({ fullName, storeName, email, password, currency, timezone })
        : await signIn({ email, password });
      onAuthenticated(session);
    } catch (cause) {
      setError(cause instanceof ApiError
        ? cause.message
        : "Could not connect to SmartStock. Start the backend and check that MySQL is configured.");
      setBusy(false);
    }
  };

  return (
    <main className="ss-auth">
      <section className="ss-auth__card" aria-labelledby="auth-title">
        <div className="ss-auth__brand"><span aria-hidden="true">S</span> SmartStock</div>
        <h1 id="auth-title">{creating ? "Create your store account" : "Welcome back"}</h1>
        <p>{creating ? "Set up your owner account to get started." : "Sign in to manage your store."}</p>
        <form onSubmit={submit}>
          {creating && (
            <>
              <label>
                Your name
                <input required maxLength={120} autoComplete="name" value={fullName} onChange={(e) => setFullName(e.target.value)} />
              </label>
              <label>
                Store name
                <input required maxLength={150} value={storeName} onChange={(e) => setStoreName(e.target.value)} />
              </label>
            </>
          )}
          <label>
            Email
            <input required type="email" maxLength={254} autoComplete="email" value={email} onChange={(e) => setEmail(e.target.value)} />
          </label>
          <label>
            Password
            <input required type="password" minLength={creating ? 12 : 1} maxLength={72}
              autoComplete={creating ? "new-password" : "current-password"}
              value={password} onChange={(e) => setPassword(e.target.value)} />
            {creating && <small>Use at least 12 characters.</small>}
          </label>
          {creating && (
            <div className="ss-auth__row">
              <label>
                Currency
                <input required minLength={3} maxLength={3} value={currency} onChange={(e) => setCurrency(e.target.value.toUpperCase())} />
              </label>
              <label>
                Time zone
                <input required maxLength={50} value={timezone} onChange={(e) => setTimezone(e.target.value)} />
              </label>
            </div>
          )}
          {error && <div className="ss-auth__error" role="alert">{error}</div>}
          <button type="submit" disabled={busy}>{busy ? "Please wait…" : creating ? "Create account" : "Sign in"}</button>
        </form>
        <button className="ss-auth__switch" type="button" disabled={busy}
          onClick={() => { setCreating((value) => !value); setError(""); }}>
          {creating ? "Already have an account? Sign in" : "New to SmartStock? Create a store account"}
        </button>
      </section>
    </main>
  );
}

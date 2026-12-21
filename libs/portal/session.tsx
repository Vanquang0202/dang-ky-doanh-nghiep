"use client";

import { createContext, useCallback, useContext, useEffect, useState, type FormEvent, type ReactNode } from "react";
import { usePathname, useRouter } from "next/navigation";

type User = { fullName: string; login: string; email: string; roles: string[] };
type Session = { token: string; user: User; expires: number };
type Actions = { session: Session | null; update: (value: Session | null) => void };
const Auth = createContext<Actions | null>(null);

async function profile(token: string) {
  const response = await fetch("/api/v1/me", {
    headers: { Authorization: "Bearer " + token },
    cache: "no-store",
  });
  if (!response.ok) throw Error("Không thể xác thực phiên đăng nhập.");
  return await response.json() as User;
}

export function SessionProvider({ children }: { children: ReactNode }) {
  const [session, update] = useState<Session | null>(null);
  const path = usePathname();
  const router = useRouter();

  useEffect(() => {
    if (!session && path !== "/login") router.replace("/login");
    if (session && path === "/login") router.replace("/");
  }, [session, path, router]);

  const refresh = useCallback(async () => {
    if (!session) return;
    try {
      const user = await profile(session.token);
      update(current => current === session ? { ...session, user } : current);
    } catch {
      update(current => current === session ? null : current);
    }
  }, [session]);

  useEffect(() => {
    if (!session) return;
    const timer = setTimeout(() => update(null), Math.max(0, session.expires - Date.now()));
    const check = setInterval(refresh, 60000);
    window.addEventListener("focus", refresh);
    return () => {
      clearTimeout(timer);
      clearInterval(check);
      window.removeEventListener("focus", refresh);
    };
  }, [session, refresh]);

  return <Auth.Provider value={{ session, update }}>{children}</Auth.Provider>;
}

export function Login({ officer }: { officer: boolean }) {
  const { update } = useContext(Auth)!;
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    setBusy(true);
    setError("");
    try {
      const response = await fetch("/api/v1/auth/login", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ login: form.get("login"), password: form.get("password") }),
      });
      if (!response.ok) {
        setError(response.status === 401 ? "Tài khoản hoặc mật khẩu không đúng."
          : response.status === 429 ? "Đăng nhập quá nhiều lần. Vui lòng thử lại sau một phút."
          : "Không thể đăng nhập. Vui lòng thử lại.");
        return;
      }
      const { accessToken, expiresIn } = await response.json();
      const expires = Date.now() + expiresIn * 1000;
      update({ token: accessToken, expires, user: await profile(accessToken) });
    } catch {
      setError("Không kết nối được dịch vụ xác thực.");
    } finally {
      setBusy(false);
    }
  }

  return <section>
    <h1>Đăng nhập {officer ? "cán bộ" : "người dân"}</h1>
    <form onSubmit={submit}>
      <label htmlFor="login">Tên đăng nhập</label>
      <input id="login" name="login" autoComplete="username" required maxLength={100} />
      <label htmlFor="password">Mật khẩu</label>
      <input id="password" name="password" type="password" autoComplete="current-password" required />
      {error && <p role="alert">{error}</p>}
      <button disabled={busy}>{busy ? "Đang đăng nhập…" : "Đăng nhập"}</button>
    </form>
  </section>;
}

export function Account() {
  const { session, update } = useContext(Auth)!;
  if (!session) return null;
  const { user } = session;
  return <section>
    <h1>Thông tin tài khoản</h1>
    <dl>
      <dt>Họ và tên</dt><dd>{user.fullName}</dd>
      <dt>Tên đăng nhập</dt><dd>{user.login}</dd>
      <dt>Email</dt><dd>{user.email || "Chưa cập nhật"}</dd>
      <dt>Vai trò</dt><dd>{user.roles.includes("OFFICER") ? "Cán bộ" : "Người dân"}</dd>
    </dl>
    {user.roles.includes("FORM_MANAGER") &&
      <details><summary>Quản lý biểu mẫu</summary>Đã cấp quyền quản lý biểu mẫu.</details>}
    <button onClick={() => update(null)}>Đăng xuất</button>
  </section>;
}

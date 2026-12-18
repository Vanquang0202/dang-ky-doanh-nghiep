import { Portal } from "../../../libs/portal/navigation";
import { SessionProvider } from "../../../libs/portal/session";
import "../../../libs/portal/style.css";
import "./global.css";

export const metadata = { title: "Đăng ký doanh nghiệp | Người dân" };

export default function Layout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="vi">
      <body>
        <header><div><strong>Đăng ký doanh nghiệp</strong>Phân hệ người dân</div></header>
        <main><SessionProvider><Portal officer={false}>{children}</Portal></SessionProvider></main>
      </body>
    </html>
  );
}

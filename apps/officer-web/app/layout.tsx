import { Portal } from "../../../libs/portal/navigation";
import { SessionProvider } from "../../../libs/portal/session";
import "../../../libs/portal/style.css";
import "./global.css";

export const metadata = { title: "Đăng ký doanh nghiệp | Cán bộ" };

export default function Layout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="vi">
      <body>
        <header><div><strong>Đăng ký doanh nghiệp</strong>Phân hệ cán bộ</div></header>
        <main><SessionProvider><Portal officer={true}>{children}</Portal></SessionProvider></main>
      </body>
    </html>
  );
}

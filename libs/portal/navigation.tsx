
"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { useEffect, useState, type ReactNode } from "react";
import { useSession } from "./session";

const normalize = (value: string) =>
  value
    .toLocaleLowerCase("vi")
    .normalize("NFD")
    .replace(/\p{M}/gu, "")
    .replaceAll("đ", "d");

function Icon({ name }: { name: string }) {
  const paths: Record<string, ReactNode> = {
    home: (
      <>
        <path d="m3 10 9-7 9 7v10H3z" />
        <path d="M9 20v-7h6v7" />
      </>
    ),
    building: (
      <>
        <rect x="5" y="3" width="14" height="18" rx="1" />
        <path d="M9 7h1m4 0h1M9 11h1m4 0h1M9 15h1m4 0h1M10 21v-3h4v3" />
      </>
    ),
    file: (
      <>
        <path d="M6 3h8l5 5v13H6zM14 3v6h5" />
        <path d="M9 13h7M9 17h7" />
      </>
    ),
    folder: (
      <path d="M3 7V5h7l3 3h8v12H3z" />
    ),
    users: (
      <>
        <circle cx="9" cy="8" r="3" />
        <path d="M3 20v-3a6 6 0 0 1 12 0v3M16 5a3 3 0 0 1 0 6M21 20v-3a5 5 0 0 0-4-5" />
      </>
    ),
    user: (
      <>
        <circle cx="12" cy="8" r="4" />
        <path d="M4 21v-2a8 8 0 0 1 16 0v2" />
      </>
    ),
    search: (
      <>
        <circle cx="10" cy="10" r="6" />
        <path d="m15 15 6 6" />
      </>
    ),
    location: (
      <>
        <path d="M20 10c0 6-8 12-8 12S4 16 4 10a8 8 0 1 1 16 0Z" />
        <circle cx="12" cy="10" r="3" />
      </>
    ),
    logout: (
      <>
        <path d="M10 3H4v18h6M9 12h12m-5-5 5 5-5 5" />
      </>
    ),
    arrow: <path d="M4 12h16m-6-6 6 6-6 6" />,
    dashboard: (
      <>
        <rect x="3" y="3" width="7" height="7" rx="1" />
        <rect x="14" y="3" width="7" height="7" rx="1" />
        <rect x="3" y="14" width="7" height="7" rx="1" />
        <rect x="14" y="14" width="7" height="7" rx="1" />
      </>
    ),
  };

  return (
    <svg
      width="20"
      height="20"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.7"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      {paths[name] || paths.file}
    </svg>
  );
}

export function Portal({
  children,
  officer,
}: {
  children: ReactNode;
  officer: boolean;
}) {
  const { session, update } = useSession();
  const path = usePathname();

  if (path === "/login") return children;
  if (!session) return null;

  const user = session.user;
  const canManageForms = user.roles.includes("FORM_MANAGER");

  const initials = user.fullName
    .trim()
    .split(/\s+/)
    .slice(-2)
    .map((word) => word.charAt(0))
    .join("")
    .toUpperCase();

  const pageName =
    path.startsWith("/applications/") ? "Chi tiết hồ sơ" :
    path === "/applications" ? (officer ? "Quản lý hồ sơ" : "Hồ sơ của tôi") :
    path.startsWith("/procedures/") ? "Biểu mẫu thủ tục" :
    path === "/forms"
      ? "Quản lý phiên bản"
      : path === "/account"
        ? "Thông tin tài khoản"
        : "Trang chủ";

  const navItem = (
    href: string,
    label: string,
    icon: string
  ) => {
    const active = path === href || (href === "/applications" && path.startsWith("/applications/"));
    return (
      <Link
        href={href}
        className={"dk-nav-link" + (active ? " is-active" : "")}
        aria-current={active ? "page" : undefined}
      >
        <Icon name={icon} />
        <span>{label}</span>
      </Link>
    );
  };

  return (
    <div className={officer ? "dk-shell dk-staff" : "dk-shell dk-public"}>
      <nav className="dk-navigation" aria-label="Điều hướng chính">

        {officer && (
          <div className="dk-sidebar-brand">
            <div className="dk-logo">
              <Icon name="building" />
            </div>
            <div>
              <b>DKDN</b>
              <span>Hệ thống quản trị</span>
            </div>
          </div>
        )}

        <div className="dk-nav-main">
          {officer && (
            <div className="dk-nav-heading">NGHIỆP VỤ</div>
          )}

          {navItem("/", "Trang chủ", officer ? "dashboard" : "home")}

          {officer && canManageForms && (
            navItem("/forms", "Quản lý biểu mẫu", "file")
          )}

          {officer && user.roles.includes("OFFICER") &&
            navItem("/applications", "Quản lý hồ sơ", "folder")}

          {!officer && (
            <>
              {navItem("/#procedures", "Tra cứu thủ tục", "search")}
              {navItem("/applications", "Hồ sơ của tôi", "folder")}
            </>
          )}

          {officer && (
            <div className="dk-nav-heading dk-nav-account">
              TÀI KHOẢN
            </div>
          )}

          {navItem("/account", "Tài khoản", "user")}
        </div>

        {officer && (
          <button
            className="dk-sidebar-logout"
            onClick={() => update(null)}
          >
            <Icon name="logout" />
            Đăng xuất
          </button>
        )}
      </nav>

      <div className="dk-main">
        <div className="dk-topbar">
          <div className="dk-breadcrumb">
            {officer ? "Phân hệ cán bộ" : "Phân hệ người dân"}
            <span> / </span>
            {pageName}
          </div>

          <div className="dk-user-menu">
            <Link href="/account" className="dk-user-link">
              <div className="dk-avatar">{initials}</div>

              <div className="dk-user-info">
                <b>{user.fullName}</b>
                <span>{officer ? "Cán bộ" : "Người dân"}</span>
              </div>
            </Link>

            <button
              className="dk-topbar-logout"
              title="Đăng xuất"
              aria-label="Đăng xuất"
              onClick={() => update(null)}
            >
              <Icon name="logout" />
            </button>
          </div>
        </div>

        <div className="workspace dk-workspace">
          {children}
        </div>
      </div>
    </div>
  );
}

export function CitizenCatalog() {
  const { session } = useSession();
  const [query, setQuery] = useState("");
  const [group, setGroup] = useState("all");

  const [catalog,setCatalog] = useState<{code:string;name:string;group:string;icon:string}[]>([]);
  const [notice,setNotice] = useState("Đang tải thủ tục…");
  const token=session?.token;
  useEffect(()=>{
    if (!token) return;
    const controller=new AbortController();
    fetch("/api/v1/procedures",{headers:{Authorization:"Bearer "+token},signal:controller.signal}).then(async r=>{
      if(!r.ok) throw Error();
      const {items}=await r.json();
      setCatalog(items.map((p:{code:string;name:string})=>({...p,group:p.name.includes("thành lập")?"Thành lập doanh nghiệp":p.name.includes("thay đổi")?"Thay đổi đăng ký":"Thủ tục khác",icon:"file"})));
      setNotice("");
    }).catch(()=>{if(!controller.signal.aborted)setNotice("Không tải được danh mục thủ tục.");});
    return ()=>controller.abort();
  },[token]);
  const items = catalog.filter((item) => {
    const matchesQuery = normalize(
      item.code + " " + item.name
    ).includes(normalize(query.trim()));

    return matchesQuery &&
      (group === "all" || item.group === group);
  });

  if (!session) return null;

  return (
    <div className="dk-citizen-home">
      <div className="dk-hero">
        <div className="dk-eyebrow">
          DỊCH VỤ ĐĂNG KÝ TRỰC TUYẾN
        </div>

        <h1>Cổng đăng ký doanh nghiệp</h1>

        <p>
          Tra cứu thủ tục, chuẩn bị hồ sơ và theo dõi
          kết quả đăng ký doanh nghiệp trực tuyến.
        </p>

        <div className="dk-search">
          <Icon name="search" />

          <input
            id="search"
            type="search"
            aria-label="Tìm theo tên hoặc mã thủ tục"
            placeholder="Nhập tên hoặc mã thủ tục..."
            value={query}
            onChange={(event) => setQuery(event.target.value)}
          />
        </div>
      </div>

      <div id="procedures" className="dk-content-block">
        <div className="dk-section-heading">
          <div>
            <h2>Thủ tục đăng ký doanh nghiệp</h2>
            <p>Tra cứu danh mục thủ tục theo nhu cầu của bạn.</p>
          </div>

          <span className="dk-count">
            {items.length} thủ tục
          </span>
        </div>

        <div className="dk-filter-tabs">
          {[
            ["all", "Tất cả thủ tục"],
            ["Thành lập doanh nghiệp", "Thành lập doanh nghiệp"],
            ["Thay đổi đăng ký", "Thay đổi đăng ký"],
          ].map(([value, label]) => (
            <button
              key={value}
              type="button"
              className={group === value ? "is-active" : ""}
              aria-pressed={group === value}
              onClick={() => setGroup(value)}
            >
              {label}
            </button>
          ))}
        </div>

        <div className="dk-procedure-grid">
          {items.map((item) => (
            <article className="dk-procedure-card" key={item.code}>
              <div className="dk-card-top">
                <div className="dk-card-icon">
                  <Icon name={item.icon} />
                </div>

                <span className="dk-code">{item.code}</span>
              </div>

              <span className="dk-category">{item.group}</span>

              <h3>{item.name}</h3>

              <div className="dk-card-footer">
                <Link href={"/procedures/"+encodeURIComponent(item.code)}>Mở biểu mẫu</Link>
              </div>
            </article>
          ))}
        </div>

        {notice && <p role="status">{notice}</p>}
        {!notice && !items.length && (
          <div className="dk-empty">
            <Icon name="search" />
            <h3>Không tìm thấy thủ tục phù hợp.</h3>
            <p>Vui lòng thử từ khóa hoặc nhóm thủ tục khác.</p>

            <button
              onClick={() => {
                setQuery("");
                setGroup("all");
              }}
            >
              Xóa bộ lọc
            </button>
          </div>
        )}
      </div>

      <div id="records" className="dk-content-block">
        <div className="dk-section-heading">
          <div>
            <h2>Hồ sơ của tôi</h2>
            <p>Theo dõi tiến độ và kết quả giải quyết hồ sơ.</p>
          </div>
        </div>

        <p>Xem lại hồ sơ đã tạo hoặc tiếp tục nhập hồ sơ nháp.</p>
        <Link href="/applications">Xem hồ sơ của tôi</Link>
      </div>
    </div>
  );
}

export function OfficerDashboard() {
  const { session } = useSession();

  if (!session) return null;

  const canManageForms =
    session.user.roles.includes("FORM_MANAGER");

  return (
    <div className="dk-dashboard">
      <div className="dk-dashboard-heading">
        <div className="dk-eyebrow">KHÔNG GIAN LÀM VIỆC</div>

        <h1>Xin chào, {session.user.fullName}!</h1>

        <p>
          Quản lý và xử lý hồ sơ đăng ký doanh nghiệp.
        </p>
      </div>

      <div className="dk-section-heading">
        <div>
          <h2>Tổng quan hồ sơ</h2>
          <p>Chưa kết nối dữ liệu thống kê hồ sơ.</p>
        </div>
      </div>

      <div className="dk-stat-grid">
        {[
          ["Chờ tiếp nhận", "blue"],
          ["Đang xử lý", "orange"],
          ["Chờ bổ sung", "purple"],
          ["Đã giải quyết", "green"],
        ].map(([label, color]) => (
          <div className="dk-stat-card" key={label}>
            <div className={"dk-stat-icon " + color}>
              <Icon name="folder" />
            </div>

            <span>{label}</span>
            <b>—</b>
            <small>Chưa có dữ liệu thống kê</small>
          </div>
        ))}
      </div>

      <div className="dk-section-heading dk-feature-heading">
        <div>
          <h2>Chức năng nghiệp vụ</h2>
          <p>Truy cập các chức năng được phân quyền.</p>
        </div>
      </div>

      <div className="dk-feature-grid">
        {canManageForms && (
          <article className="dk-feature-card">
            <div className="dk-card-icon">
              <Icon name="file" />
            </div>

            <h3>Quản lý biểu mẫu</h3>

            <p>
              Tạo, chỉnh sửa, quản lý phiên bản và phát hành
              biểu mẫu đăng ký doanh nghiệp.
            </p>

            <Link href="/forms" className="dk-primary-link">
              Quản lý biểu mẫu
              <Icon name="arrow" />
            </Link>
          </article>
        )}

        {session.user.roles.includes("OFFICER") && <article className="dk-feature-card">
          <div className="dk-card-icon muted">
            <Icon name="folder" />
          </div>

          <h3>Quản lý hồ sơ</h3>

          <p>Xem hàng chờ, hồ sơ được giao và nội dung các lần nộp.</p>

          <Link href="/applications" className="dk-primary-link">
            Xem hồ sơ <Icon name="arrow" />
          </Link>
        </article>}
      </div>
    </div>
  );
}

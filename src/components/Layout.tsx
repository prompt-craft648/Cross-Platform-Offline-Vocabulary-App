import type { ReactNode } from 'react';
import {
  BookOpen,
  GraduationCap,
  Home,
  RotateCw,
  Settings,
} from 'lucide-react';
import { triggerHaptic } from '../utils/haptics';

export type TabId = 'home' | 'learn' | 'review' | 'books' | 'settings';

interface LayoutProps {
  activeTab: TabId;
  onChangeTab: (tab: TabId) => void;
  learnBadge: number;
  reviewBadge: number;
  activeBookName: string;
  children: ReactNode;
}

interface NavItem {
  id: TabId;
  label: string;
  icon: typeof Home;
  badge?: number;
  isReview?: boolean;
}

export function Layout({
  activeTab,
  onChangeTab,
  learnBadge,
  reviewBadge,
  activeBookName,
  children,
}: LayoutProps) {
  const navItems: NavItem[] = [
    { id: 'home', label: '概览', icon: Home },
    { id: 'learn', label: '学新词', icon: GraduationCap, badge: learnBadge },
    { id: 'review', label: '复习', icon: RotateCw, badge: reviewBadge, isReview: true },
    { id: 'books', label: '词书', icon: BookOpen },
    { id: 'settings', label: '设置', icon: Settings },
  ];

  return (
    <div className="app-shell">
      <aside className="sidebar">
        <div className="brand">
          <div className="brand-mark">×1.5</div>
          <div>
            <div className="brand-title">倍增词典</div>
            <div className="brand-sub">纯离线 · 多端自适应</div>
          </div>
        </div>

        {navItems.map((item) => {
          const Icon = item.icon;
          const isActive = activeTab === item.id;
          return (
            <button
              key={item.id}
              type="button"
              onClick={() => onChangeTab(item.id)}
              className={`side-nav-btn ${isActive ? 'active' : ''} ${
                item.isReview ? 'review-tab' : ''
              }`}
            >
              <span className="side-nav-left">
                <Icon size={18} />
                <span>{item.label}</span>
              </span>
              {typeof item.badge === 'number' && item.badge > 0 && (
                <span className={`side-badge ${item.isReview ? 'review' : ''}`}>
                  {item.badge > 99 ? '99+' : item.badge}
                </span>
              )}
            </button>
          );
        })}

        <div className="sidebar-footer">
          <div style={{ fontWeight: 700, color: 'var(--text)', marginBottom: 4 }}>
            当前词书
          </div>
          <div style={{ overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
            {activeBookName || '未选择词书'}
          </div>
          <div style={{ marginTop: 8, fontSize: 11 }}>
            数据全部保存于本地 IndexedDB，无需联网。
          </div>
        </div>
      </aside>

      <main className="main-area">
        <div className="main-container">
          <div key={activeTab} className="view-transition">
            {children}
          </div>
        </div>
      </main>

      <nav className="bottom-nav" aria-label="主导航">
        {navItems.map((item) => {
          const Icon = item.icon;
          const isActive = activeTab === item.id;
          return (
            <button
              key={item.id}
              type="button"
              onClick={() => {
                if (activeTab !== item.id) triggerHaptic('light');
                onChangeTab(item.id);
              }}
              className={`nav-btn ${isActive ? 'active' : ''} ${
                item.isReview ? 'review-tab' : ''
              }`}
            >
              <span className="nav-icon-pill">
                <Icon size={20} strokeWidth={isActive ? 2.3 : 1.9} />
              </span>
              <span>{item.label}</span>
              {typeof item.badge === 'number' && item.badge > 0 && (
                <span className={`nav-badge ${item.isReview ? 'review' : ''}`}>
                  {item.badge > 99 ? '99+' : item.badge}
                </span>
              )}
            </button>
          );
        })}
      </nav>
    </div>
  );
}

import { useEffect, useState } from 'react';

const CONFETTI_PIECES = Array.from({ length: 22 }, (_, i) => {
  const colors = ['#0f766e', '#10b981', '#2563eb', '#f59e0b', '#f43f5e'];
  const angle = -70 + (i / 21) * 140;
  const rad = (angle * Math.PI) / 180;
  const distance = 90 + (i % 4) * 32;
  return {
    id: i,
    color: colors[i % colors.length],
    tx: Math.round(Math.sin(rad) * distance),
    ty: Math.round(-Math.cos(rad) * distance * 0.85 + (i % 3) * 18),
    rot: (i * 53) % 360,
    delay: (i % 5) * 28,
    size: 6 + (i % 3) * 2,
    isCircle: i % 4 === 0,
  };
});

export function CelebrationBurst() {
  const [visible, setVisible] = useState(true);

  useEffect(() => {
    const timer = window.setTimeout(() => setVisible(false), 1400);
    return () => window.clearTimeout(timer);
  }, []);

  if (!visible) return null;

  return (
    <div className="celebration-burst" aria-hidden="true">
      {CONFETTI_PIECES.map((p) => (
        <span
          key={p.id}
          className={`confetti-piece ${p.isCircle ? 'circle' : ''}`}
          style={{
            width: p.size,
            height: p.isCircle ? p.size : p.size * 1.4,
            background: p.color,
            animationDelay: `${p.delay}ms`,
            ['--tx' as string]: `${p.tx}px`,
            ['--ty' as string]: `${p.ty}px`,
            ['--rot' as string]: `${p.rot}deg`,
          }}
        />
      ))}
    </div>
  );
}

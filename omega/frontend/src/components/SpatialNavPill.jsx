import { useId } from 'react';
import { motion } from 'framer-motion';
import { SPRING_SNAPPY } from '../lib/motion';
import {
  Home,
  FolderOpen,
  Laptop,
  Layers,
  MessageSquare,
  PackageSearch,
  Radar,
  Settings,
  ShieldCheck,
  UserCheck,
} from 'lucide-react';
import { resolveVisibleNavItems } from '../lib/useTenantProfileConfig';

const NAV_ITEMS = [
  { id: 'expedientes', label: 'Expedientes', ariaLabel: 'Expedientes', icon: FolderOpen },
  { id: 'seguridad_despacho', label: 'Seguridad del Despacho', ariaLabel: 'Seguridad del Despacho — inspección efímera de adjuntos y enlaces', icon: ShieldCheck },
  { id: 'inicio', label: 'Inicio', ariaLabel: 'Inicio', icon: Home },
  { id: 'equipo', label: 'Equipos', ariaLabel: 'Equipos — revisar mi dispositivo', icon: Laptop },
  { id: 'exposicion', label: 'Enlaces y OSINT', ariaLabel: 'Enlaces, dominios y correos — verificación y OSINT', icon: Radar },
  { id: 'amenazas', label: 'Amenazas', ariaLabel: 'Amenazas — campañas y CVEs', icon: Layers },
  { id: 'repo_scanner', label: 'Proyectos', ariaLabel: 'Proyectos — escaneo estático de repositorios y dependencias', icon: PackageSearch },
  { id: 'preguntar', label: 'Asistente', ariaLabel: 'Asistente — consultas con citas', icon: MessageSquare, dividerBefore: true },
  { id: 'cuenta', label: 'Cuenta y Ajustes', ariaLabel: 'Cuenta y Ajustes — perfil, seguridad y configuración', icon: UserCheck },
];

function getLedClass(id, { pcVerdict, usbConnected, apiOnline, isLoadingChat, authConnected }) {
  if (id === 'inicio') {
    if (!apiOnline) return 'bg-[#2F6FED]';
    if (pcVerdict === 'alert' || pcVerdict === 'suspicious' || pcVerdict === 'high') {
      return 'bg-rose-500';
    }
    if (pcVerdict === 'warning' || pcVerdict === 'watch') return 'bg-amber-400';
    return 'bg-emerald-400';
  }
  if (id === 'equipo' && usbConnected) {
    return 'bg-[#2F6FED]';
  }
  if (id === 'preguntar' && isLoadingChat) {
    return 'bg-[#2F6FED] omega-core-pulse';
  }
  if (id === 'cuenta' && authConnected) {
    return 'bg-emerald-400';
  }
  return null;
}

export function SpatialNavPill({
  activeNav,
  onSelectNav,
  pcVerdict = null,
  usbConnected = false,
  apiOnline = true,
  isLoadingChat = false,
  authConnected = false,
  compact = false,
  visibleModuleIds = null,
  moduleLabels = null,
}) {
  const pillId = useId();
  const visibleItems = resolveVisibleNavItems(NAV_ITEMS, {
    visibleModules: visibleModuleIds,
    moduleLabels,
  });
  return (
    <nav
      aria-label="Navegación espacial OMEGA"
      className={`roam-pill-nav inline-flex items-center rounded-[14px] p-1 select-none ${compact ? 'gap-0.5' : 'gap-1'
        }`}
    >
      {visibleItems.map((item) => {
        const Icon = item.icon;
        const isActive = activeNav === item.id;
        const ledClass = getLedClass(item.id, {
          pcVerdict,
          usbConnected,
          apiOnline,
          isLoadingChat,
          authConnected,
        });

        return (
          <div key={item.id} className="inline-flex items-center">
            {item.dividerBefore && (
              <span
                aria-hidden="true"
                className="mx-1 h-4 w-px bg-white/[0.1] shrink-0"
              />
            )}

            <button
              type="button"
              onClick={() => onSelectNav(item.id)}
              aria-label={item.ariaLabel}
              aria-current={isActive ? 'page' : undefined}
              title={item.ariaLabel}
              className={`group relative flex flex-col items-center justify-center rounded-[10px] transition-[transform,background-color,color,width,box-shadow] duration-150 ease-kowalski cursor-pointer active:scale-[0.95] ${compact
                  ? isActive
                    ? 'h-8 w-12'
                    : 'h-8 w-8'
                  : isActive
                    ? 'h-8 w-12 xl:h-9 xl:w-16'
                    : 'h-8 w-8 xl:h-9 xl:w-10'
                } ${isActive
                  ? 'bg-[rgba(28,36,56,0.65)] text-[#F2F2F4] border border-[#2F6FED]/45 shadow-[inset_0_1px_0_rgba(255,255,255,0.12),0_0_24px_rgba(47,111,237,0.25)]'
                  : 'bg-transparent text-[#9A9AA2] border border-transparent hover:bg-white/[0.06] hover:text-[#F2F2F4]'
                }`}
            >
              <Icon className="h-[15px] w-[15px]" strokeWidth={isActive ? 2.1 : 1.75} />

              {/* Subrayado discreto de estado activo en único azul principal */}
              {isActive && (
                <motion.span
                  layoutId={`${pillId}-underline`}
                  transition={SPRING_SNAPPY}
                  aria-hidden="true"
                  className="mt-1 h-[2px] w-4 rounded-full bg-[#2F6FED] shadow-[0_0_8px_rgba(47,111,237,0.7)]"
                />
              )}

              {ledClass && (
                <span
                  aria-hidden="true"
                  className={`absolute top-1 right-1 h-1.5 w-1.5 rounded-full ring-2 ring-[#0F131B] ${ledClass}`}
                />
              )}

              {/* Tooltip flotante discreto */}
              <span
                role="tooltip"
                className="apple-tooltip pointer-events-none opacity-0 scale-95 translate-y-1 group-hover:opacity-100 group-hover:scale-100 group-hover:translate-y-0 transition-[opacity,transform] duration-150 ease-kowalski origin-top absolute top-full mt-2 left-1/2 -translate-x-1/2 z-50 whitespace-nowrap rounded-full px-2.5 py-0.5 text-[11px] font-medium text-[#F2F2F4]"
              >
                {item.label}
              </span>
            </button>
          </div>
        );
      })}
    </nav>
  );
}

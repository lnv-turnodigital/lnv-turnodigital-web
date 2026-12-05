tailwind.config = {
  theme: {
    extend: {
      fontFamily: {
        sans: ['Inter', 'system-ui', '-apple-system', 'sans-serif'],
        display: ['"Plus Jakarta Sans"', 'Inter', 'system-ui', 'sans-serif'],
      },
      colors: {
        lnv: {
          navy: '#132F5B',
          navyHover: '#1A3F7A',
          navyDeep: '#0D2242',
          navySoft: '#EAF0F8',
          steel: '#255799',
          steelSoft: '#EFF5FC',
          green: '#58B426',
          greenDark: '#3D8516',
          greenSoft: '#ECF7E5',
          greenBorder: '#C6E8B3',
          bg: '#F4F6F9',
          surface: '#FFFFFF',
          border: '#DCE3EC',
          ink: '#1B2738',
          muted: '#526277',
          slate: '#6E7F94',
          amber: '#D97706',
          amberSoft: '#FEF3C7',
          info: '#1D4ED8',
          infoSoft: '#DBEAFE',
          red: '#DC2626',
          redSoft: '#FEE2E2',
        }
      },
      boxShadow: {
        card: '0 1px 3px 0 rgba(19, 47, 91, 0.06), 0 1px 2px -1px rgba(19, 47, 91, 0.04)',
        elevated: '0 8px 24px -6px rgba(19, 47, 91, 0.11), 0 2px 6px -2px rgba(19, 47, 91, 0.05)',
      }
    }
  }
};

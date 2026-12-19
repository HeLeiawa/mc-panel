export function applyTheme(theme: string) {
  document.documentElement.classList.toggle('dark', theme === 'dark')
  localStorage.setItem('mc_theme', theme)
}

export function currentTheme(): string {
  return localStorage.getItem('mc_theme') || 'light'
}

export function toggleTheme(): string {
  const next = currentTheme() === 'dark' ? 'light' : 'dark'
  applyTheme(next)
  return next
}

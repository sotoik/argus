<template>
  <header class="topbar">
    <RouterLink to="/" class="brand">
      <svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true">
        <path d="M2 17h7l3-10 3 10h7" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linejoin="round" stroke-linecap="round" />
      </svg>
      Faultline
    </RouterLink>
  </header>
  <main class="page">
    <RouterView />
  </main>
</template>

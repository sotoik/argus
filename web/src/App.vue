<script setup>
import { useRouter } from "vue-router";
import { account, logout } from "./auth";

const router = useRouter();

async function signOut() {
  await logout();
  router.push("/login");
}
</script>

<template>
  <header class="topbar">
    <RouterLink to="/" class="brand">
      <svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true">
        <path d="M2 12s3.6-6.5 10-6.5S22 12 22 12s-3.6 6.5-10 6.5S2 12 2 12z" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round" />
        <circle cx="12" cy="12" r="2.8" fill="currentColor" />
      </svg>
      Argus
    </RouterLink>
    <div v-if="account" class="account">
      <span>{{ account.readOnly ? "Demo" : account.email }}</span>
      <button type="button" @click="signOut">Log out</button>
    </div>
  </header>
  <p v-if="account?.readOnly" class="demo-note">
    This is a read-only demo with sample data. It resets every 30 minutes.
  </p>
  <main class="page">
    <RouterView />
  </main>
</template>

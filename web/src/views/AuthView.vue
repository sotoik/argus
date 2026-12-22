<script setup>
import { computed, onMounted, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { api } from "../api";
import { login, loginAsDemo, signup } from "../auth";

const props = defineProps({ mode: { type: String, required: true } });

const route = useRoute();
const router = useRouter();

const email = ref("");
const password = ref("");
const error = ref("");
const busy = ref(false);
const options = ref({ signup: true, demo: false });
const isSignup = computed(() => props.mode === "signup");

const MESSAGES = {
  400: "Check the email address, and use a password of 10 to 72 characters.",
  401: "Wrong email or password.",
  429: "Too many attempts. Wait a while, then try again.",
  403: "Sign-up is closed on this server.",
  409: "That email already has an account. Log in instead.",
};

const submit = () => enter(() => (isSignup.value ? signup : login)(email.value, password.value));

async function enter(signIn) {
  error.value = "";
  busy.value = true;
  try {
    await signIn();
    const next = String(route.query.next ?? "/");
    // Only follow `next` to a page of this dashboard.
    await router.replace(router.resolve(next).matched.length ? next : "/");
  } catch (e) {
    error.value = MESSAGES[e.status] ?? "Something went wrong. Try again.";
  } finally {
    busy.value = false;
  }
}

onMounted(async () => {
  try {
    options.value = await api.authOptions();
  } catch {
    // Server unreachable: logging in shows the error.
  }
});
watch(() => props.mode, () => (error.value = ""));
</script>

<template>
  <section class="auth">
    <h1>{{ isSignup ? "Create your account" : "Log in" }}</h1>
    <div v-if="options.demo && !isSignup" class="auth-demo">
      <button type="button" class="primary" :disabled="busy" @click="enter(loginAsDemo)">Explore the demo</button>
      <small class="muted">Sample data, read-only. No account needed.</small>
    </div>
    <form @submit.prevent="submit">
      <label>
        Email
        <input v-model="email" type="email" autocomplete="username" maxlength="254" required />
      </label>
      <label>
        Password
        <input
          v-model="password"
          type="password"
          :autocomplete="isSignup ? 'new-password' : 'current-password'"
          :minlength="isSignup ? 10 : undefined"
          maxlength="72"
          required
        />
        <small v-if="isSignup">At least 10 characters.</small>
      </label>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <button type="submit" class="primary" :disabled="busy">{{ isSignup ? "Sign up" : "Log in" }}</button>
    </form>
    <p v-if="isSignup || options.signup" class="muted">
      <template v-if="isSignup">
        Already have an account? <RouterLink :to="{ path: '/login', query: route.query }">Log in</RouterLink>
      </template>
      <template v-else>
        New here? <RouterLink :to="{ path: '/signup', query: route.query }">Create an account</RouterLink>
      </template>
    </p>
  </section>
</template>

import { computed, ref } from "vue";
import { api } from "./api";

/** The signed-in account ({ id, email, readOnly }), or null. */
export const account = ref(null);

/** False in the demo, where the server refuses every change. */
export const canEdit = computed(() => account.value?.readOnly === false);

let checked = false;

/** Asks the server who is signed in. The answer also carries the CSRF cookie that the forms need. */
async function refresh() {
  try {
    account.value = await api.me();
  } catch (e) {
    if (e.status !== 401) throw e;
    account.value = null;
  }
  checked = true;
}

/** Runs before every page; only the first call goes to the server. */
export async function ensureChecked() {
  if (!checked) await refresh();
}

export async function login(email, password) {
  await api.login(email, password);
  await refresh();
}

export async function loginAsDemo() {
  await api.loginAsDemo();
  await refresh();
}

export async function signup(email, password) {
  await api.signup(email, password);
  await login(email, password);
}

export async function logout() {
  await api.logout();
  await refresh();
}

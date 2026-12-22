import { createRouter, createWebHistory } from "vue-router";
import { setSignedOutHandler } from "./api";
import { account, ensureChecked } from "./auth";
import AuthView from "./views/AuthView.vue";
import ProjectsView from "./views/ProjectsView.vue";
import IssuesView from "./views/IssuesView.vue";
import SourceMapsView from "./views/SourceMapsView.vue";
import IssueDetailView from "./views/IssueDetailView.vue";

export const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: "/login", component: AuthView, props: { mode: "login" }, meta: { public: true } },
    { path: "/signup", component: AuthView, props: { mode: "signup" }, meta: { public: true } },
    { path: "/", component: ProjectsView },
    { path: "/projects/:projectId", component: IssuesView, props: true },
    { path: "/projects/:projectId/sourcemaps", component: SourceMapsView, props: true },
    { path: "/issues/:issueId", component: IssueDetailView, props: true },
  ],
});

const toLogin = (from) => ({ path: "/login", query: from === "/" ? {} : { next: from } });

// The server is what protects the data. This only picks the right page to show.
router.beforeEach(async (to) => {
  try {
    await ensureChecked();
  } catch {
    return true; // server unreachable: let the page show its own error
  }
  if (!to.meta.public && !account.value) return toLogin(to.fullPath);
  if (to.meta.public && account.value) return "/";
});

setSignedOutHandler(() => {
  account.value = null;
  const current = router.currentRoute.value;
  if (!current.meta.public) router.push(toLogin(current.fullPath));
});

import { createRouter, createWebHistory } from "vue-router";
import ProjectsView from "./views/ProjectsView.vue";
import IssuesView from "./views/IssuesView.vue";
import IssueDetailView from "./views/IssueDetailView.vue";

export const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: "/", component: ProjectsView },
    { path: "/projects/:projectId", component: IssuesView, props: true },
    { path: "/issues/:issueId", component: IssueDetailView, props: true },
  ],
});

import { initializeStudioAuth } from "./auth.js";

let studioRole = await initializeStudioAuth();

const sidebar = document.querySelector("#sidebar");
const scrim = document.querySelector("#scrim");
const menuButton = document.querySelector("#menuButton");
const pageContent = document.querySelector("#pageContent");
const breadcrumb = document.querySelector("#breadcrumb");
const nav = document.querySelector("#navigation");

const overviewMarkup = pageContent.innerHTML;

const pages = {
  overview: ["Overview", "YOUR CONTROL ROOM", "Good to see you.", "Here's what's happening across OAFLIX today."],
  library: ["Content Library", "YOUR CATALOGUE", "Content Library", "Manage films, series, documentaries and short films."],
  upload: ["Upload Content", "CREATOR WORKSPACE", "Bring a new story to OAFLIX.", "Upload a title, add its details and prepare it for review."],
  reviews: ["Submission Reviews", "MODERATION QUEUE", "Review submissions.", "Inspect creator work, leave feedback and track decisions."],
  publishing: ["Publishing", "RELEASE CONTROL", "Plan what goes live.", "Manage approved titles and scheduled releases."],
  media: ["Media Library", "YOUR ASSETS", "Every asset, organised.", "Manage reusable artwork, trailers and video assets."],
  learn: ["OAFLIX LEARN", "LEARNING STUDIO", "Build something worth learning.", "Create courses, modules, lessons and assessments."],
  creators: ["Creators & Users", "PEOPLE & ACCESS", "Manage your creative network.", "Invite creators and manage authorised Studio access."],
  analytics: ["Analytics", "PLATFORM INSIGHTS", "Understand your audience.", "Explore content performance and viewer engagement."],
  archive: ["Archive & Restore", "CONTENT PRESERVATION", "Keep the catalogue clean. Keep history safe.", "Archive titles and restore them without losing engagement history."],
  settings: ["Settings", "WORKSPACE CONTROL", "Studio settings.", "Manage workspace preferences and platform configuration."]
};

const rolePages = {
  super_admin: Object.keys(pages),
  moderator: ["overview", "reviews"],
  creator: ["overview", "library", "upload", "reviews", "media", "learn"]
};
let allowedPages = [];

function applyRoleNavigation(role) {
  studioRole = role;
  allowedPages = rolePages[role] || ["overview"];
  nav.querySelectorAll("[data-page]").forEach(button => {
    button.hidden = !allowedPages.includes(button.dataset.page);
  });
  pageContent.querySelectorAll("[data-go]").forEach(button => {
    button.hidden = !allowedPages.includes(button.dataset.go);
  });
  const requestedPage = location.hash.slice(1);
  if (requestedPage && !allowedPages.includes(requestedPage)) showPage("overview");
}
applyRoleNavigation(studioRole);
window.addEventListener("studio:authorized", event => applyRoleNavigation(event.detail.role));

function showPage(key) {
  if (!allowedPages.includes(key)) key = "overview";
  const page = pages[key] || pages.overview;
  breadcrumb.textContent = page[0];
  nav.querySelectorAll("[data-page]").forEach(button => {
    const active = button.dataset.page === key;
    button.classList.toggle("active", active);
    if (active) button.setAttribute("aria-current", "page");
    else button.removeAttribute("aria-current");
  });
  if (key === "overview") {
    location.hash = "";
    pageContent.innerHTML = overviewMarkup;
    closeMenu();
    return;
  }
  location.hash = key;
  pageContent.innerHTML = `
    <div class="page-heading"><div><div class="eyebrow">${page[1]}</div><h1>${page[2]}</h1><p>${page[3]}</p></div>${key === "upload" ? '<button class="button button-primary" disabled title="Available after secure upload services are connected">＋ Start upload</button>' : ""}</div>
    <div class="notice"><span class="notice-icon">✦</span><div><strong>${page[0]} is in the foundation phase</strong><p>This section is being connected to the secure OAFLIX backend. Live data and actions will be enabled only after role checks and storage permissions are in place.</p></div><span class="notice-tag">IN DEVELOPMENT</span></div>
    <div class="panel"><div class="empty-state"><div class="empty-art">◌</div><strong>Secure connection required</strong><p>We're building this section against the existing OAFLIX accounts and database. No sample records or fake metrics are being shown as live platform data.</p></div></div>
    <footer class="footer-note">OAFLIX STUDIO <span>BUILT FOR THE NEXT FRAME.</span></footer>`;
  closeMenu();
}

function closeMenu() {
  sidebar.classList.remove("open");
  scrim.classList.remove("show");
}
nav.addEventListener("click", event => {
  const button = event.target.closest("[data-page]");
  if (button) showPage(button.dataset.page);
});
pageContent.addEventListener("click", event => {
  const button = event.target.closest("[data-go]");
  if (button) showPage(button.dataset.go);
});
menuButton.addEventListener("click", () => {
  sidebar.classList.toggle("open");
  scrim.classList.toggle("show");
});
scrim.addEventListener("click", closeMenu);

const initialPage = location.hash.slice(1);
if (initialPage && pages[initialPage] && initialPage !== "overview") showPage(initialPage);

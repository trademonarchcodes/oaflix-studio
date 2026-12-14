import { createClient } from "https://esm.sh/@supabase/supabase-js@2.120.0";

const SUPABASE_URL = "https://ucmjkynbsuwvaqtfzrcq.supabase.co";
const SUPABASE_PUBLISHABLE_KEY = "sb_publishable_M-YFR6WlHVbmPQiq6GY3Yg_-6ec8GOP";

const supabase = createClient(SUPABASE_URL, SUPABASE_PUBLISHABLE_KEY, {
  auth: {
    persistSession: true,
    autoRefreshToken: true,
    detectSessionInUrl: true,
    flowType: "pkce"
  }
});

export async function initializeStudioAuth() {
  const app = document.querySelector("#appShell");
  const gate = document.querySelector("#authGate");
  const form = document.querySelector("#loginForm");
  const emailInput = document.querySelector("#loginEmail");
  const passwordInput = document.querySelector("#loginPassword");
  const loginButton = document.querySelector("#loginButton");
  const message = document.querySelector("#authMessage");
  const title = document.querySelector("#authTitle");
  const description = document.querySelector("#authDescription");
  const signOutGate = document.querySelector("#authSignOut");
  const signOutButton = document.querySelector("#signOutButton");

  function showGate(mode, detail = "") {
    app.hidden = true;
    gate.hidden = false;
    form.hidden = mode !== "login";
    signOutGate.hidden = mode === "login";
    title.textContent = mode === "login" ? "Welcome back." : "Studio access required.";
    description.textContent = mode === "login"
      ? "Sign in with your existing OAFLIX account to continue."
      : "Your OAFLIX account is valid, but it does not currently have an active Studio membership.";
    message.textContent = detail;
  }

  async function signOut() {
    await supabase.auth.signOut();
    passwordInput.value = "";
    showGate("login", "You have been signed out.");
  }

  async function checkAccess() {
    gate.hidden = false;
    app.hidden = true;
    const { data: sessionData, error: sessionError } = await supabase.auth.getSession();
    if (sessionError) {
      showGate("login", "We couldn't restore your session. Please sign in again.");
      return;
    }
    const session = sessionData.session;
    if (!session) {
      showGate("login");
      return;
    }

    const { data: membership, error: membershipError } = await supabase
      .from("studio_memberships")
      .select("role,is_active")
      .eq("user_id", session.user.id)
      .maybeSingle();

    if (membershipError) {
      showGate("login", "Studio permissions are not ready yet. Please try again after the Studio database setup is complete.");
      return;
    }
    if (!membership || !membership.is_active) {
      showGate("denied", "Ask a Studio Super Admin to grant access. Your existing Viewer account remains unchanged.");
      return;
    }

    const roleNames = {
      super_admin: "Super Admin",
      moderator: "Moderator",
      creator: "Creator"
    };
    document.querySelector("#profileName").textContent =
      session.user.user_metadata?.full_name || session.user.email || "OAFLIX account";
    document.querySelector("#profileRole").textContent = roleNames[membership.role] || "Studio member";
    app.hidden = false;
    gate.hidden = true;
    window.dispatchEvent(new CustomEvent("studio:authorized", { detail: { role: membership.role } }));
    return membership.role;
  }

  form.addEventListener("submit", async event => {
    event.preventDefault();
    loginButton.disabled = true;
    loginButton.textContent = "Signing in…";
    message.textContent = "";
    const { error } = await supabase.auth.signInWithPassword({
      email: emailInput.value.trim(),
      password: passwordInput.value
    });
    loginButton.disabled = false;
    loginButton.textContent = "Sign in to Studio";
    if (error) {
      message.textContent = "Sign-in failed. Check your email and password, then try again.";
      return;
    }
    await checkAccess();
  });

  signOutGate.addEventListener("click", signOut);
  signOutButton.addEventListener("click", signOut);
  supabase.auth.onAuthStateChange(() => {
    queueMicrotask(() => checkAccess());
  });

  return await checkAccess();
}

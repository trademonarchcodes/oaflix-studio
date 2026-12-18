/* OAFLIX Creator Studio web auth. Only the public publishable key is used here. */
(() => {
  const SUPABASE_URL = "https://ucmjkynbsuwvaqtfzrcq.supabase.co";
  const SUPABASE_KEY = "sb_publishable_M-YFR6WlHVbmPQiq6GY3Yg_-6ec8GOP";
  const supabase = window.supabase?.createClient(SUPABASE_URL, SUPABASE_KEY);
  const byId = (id) => document.getElementById(id);
  const message = (value, kind = "error") => {
    const el = byId("form-message");
    if (el) { el.textContent = value; el.className = "form-message " + kind; }
  };
  const register = byId("register-form");
  if (register && supabase) register.addEventListener("submit", async (event) => {
    event.preventDefault();
    const data = new FormData(register);
    const name = String(data.get("name") || "").trim();
    const email = String(data.get("email") || "").trim().toLowerCase();
    const password = String(data.get("password") || "");
    const confirm = String(data.get("confirm") || "");
    if (password.length < 8) return message("Use a password with at least 8 characters.");
    if (password !== confirm) return message("Your passwords do not match.");
    const submit = register.querySelector("button[type=submit]");
    submit.disabled = true; submit.textContent = "Creating your account…";
    const { data: result, error } = await supabase.auth.signUp({
      email, password,
      options: {
        data: { full_name: name, account_type: "creator" },
        emailRedirectTo: window.location.origin + "/success.html"
      }
    });
    if (error) {
      message(error.message);
      submit.disabled = false; submit.innerHTML = 'Create Creator account <span>↗</span>';
      return;
    }
    const uid = result.user?.id || "";
    window.location.href = "success.html" + (uid ? "?uid=" + encodeURIComponent(uid) : "");
  });
  const login = byId("login-form");
  if (login && supabase) login.addEventListener("submit", async (event) => {
    event.preventDefault();
    const data = new FormData(login);
    const email = String(data.get("email") || "").trim().toLowerCase();
    const password = String(data.get("password") || "");
    const submit = login.querySelector("button[type=submit]");
    submit.disabled = true; submit.textContent = "Signing in…";
    const { data: auth, error } = await supabase.auth.signInWithPassword({ email, password });
    if (error) {
      message(error.message); submit.disabled = false; submit.innerHTML = 'Sign in to Studio <span>↗</span>'; return;
    }
    const userId = auth.user?.id;
    const { data: memberships, error: membershipError } = await supabase
      .from("studio_memberships").select("role,status").eq("user_id", userId).eq("status", "active").limit(1);
    if (membershipError || !memberships?.length) {
      await supabase.auth.signOut();
      message("Your Creator account is registered, but Studio access has not been activated yet. Send your Creator account ID to the OAFLIX team after verification.");
      submit.disabled = false; submit.innerHTML = 'Sign in to Studio <span>↗</span>'; return;
    }
    window.location.href = "download.html";
  });
  const showAccountId = (id) => {
    if (!id || !byId("account-panel")) return;
    byId("account-panel").hidden = false;
    byId("account-id").textContent = id;
    byId("copy-id").onclick = async () => {
      try { await navigator.clipboard.writeText(id); byId("copy-id").textContent = "Copied ✓"; }
      catch { byId("copy-id").textContent = "Select and copy the ID above"; }
    };
  };
  const id = new URLSearchParams(location.search).get("uid");
  if (id) showAccountId(id);
  else if (byId("account-panel") && supabase) {
    supabase.auth.getUser().then(({data}) => showAccountId(data.user?.id));
  }
  const releaseStatus = byId("release-status");
  const downloadButton = byId("download-button");
  if (releaseStatus && downloadButton) {
    // The link is always a working latest-release redirect, even if metadata is unavailable.
    const latest = "https://github.com/trademonarchcodes/oaflix-studio/releases/latest/download/OAFLIX-Studio-Android.apk";
    downloadButton.href = latest;
    downloadButton.classList.remove("disabled");
    downloadButton.removeAttribute("aria-disabled");
    downloadButton.textContent = "Download APK ↓";
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), 6000);
    fetch("https://api.github.com/repos/trademonarchcodes/oaflix-studio/releases/latest", {
      headers: { Accept: "application/vnd.github+json" }, cache: "no-store", signal: controller.signal
    })
      .then(r => { if (!r.ok) throw new Error("Release metadata unavailable"); return r.json(); })
      .then(release => {
        const apk = release.assets?.find(a => a.name === "OAFLIX-Studio-Android.apk");
        if (!apk || release.draft || release.prerelease || !/^studio-android-build-\d+$/.test(release.tag_name)) return;
        releaseStatus.textContent = (release.name || "Studio build " + release.tag_name.split("-").pop()) + " · " + (apk.size / 1000000).toFixed(1) + " MB";
      })
      .catch(() => { releaseStatus.textContent = "Latest official signed Android APK"; })
      .finally(() => clearTimeout(timeout));
  }
})();

import { initializeApp } from "https://www.gstatic.com/firebasejs/11.1.0/firebase-app.js";
import { getAuth, signInWithEmailAndPassword, onAuthStateChanged, signOut } from "https://www.gstatic.com/firebasejs/11.1.0/firebase-auth.js";
import { getFirestore, collection, doc, getDoc, getDocs, onSnapshot, setDoc, query, where } from "https://www.gstatic.com/firebasejs/11.1.0/firebase-firestore.js";
import { getFunctions, httpsCallable } from "https://www.gstatic.com/firebasejs/11.1.0/firebase-functions.js";
import { firebaseConfig } from "./firebase-config.js";

const app = initializeApp(firebaseConfig), auth = getAuth(app), db = getFirestore(app), fn = getFunctions(app);
const $ = id => document.getElementById(id);
const call = name => httpsCallable(fn, name);
let unsubscribers = [];

document.querySelectorAll(".nav").forEach(btn => btn.addEventListener("click", () => {
  document.querySelectorAll(".nav").forEach(x => x.classList.toggle("active", x === btn));
  document.querySelectorAll(".tab").forEach(x => x.classList.toggle("hidden", x.id !== btn.dataset.tab));
  $("pageTitle").textContent = btn.textContent;
}));

$("loginBtn").onclick = async () => {
  $("loginMessage").textContent = "Signing in…";
  try { await signInWithEmailAndPassword(auth, $("email").value, $("password").value); }
  catch(e) { $("loginMessage").textContent = e.message; }
};
$("signout").onclick = () => signOut(auth);

onAuthStateChanged(auth, async user => {
  unsubscribers.forEach(u => u()); unsubscribers = [];
  if (!user) { $("login").classList.remove("hidden"); $("app").classList.add("hidden"); $("signout").classList.add("hidden"); return; }
  const token = await user.getIdTokenResult(true);
  if (token.claims.admin !== true) { $("loginMessage").textContent = "This account does not have admin permission."; await signOut(auth); return; }
  $("login").classList.add("hidden"); $("app").classList.remove("hidden"); $("signout").classList.remove("hidden");
  $("connection").textContent = "Connected as " + user.email;
  loadLiveData();
});

function loadLiveData() {
  unsubscribers.push(onSnapshot(collection(db,"licenses"), snap => {
    $("activeCount").textContent = snap.docs.filter(d=>d.data().status==="active").length;
    $("licenseList").innerHTML = snap.docs.map(d => `<div class="listitem"><span>${escapeHtml(d.data().tier||"basic")} · ${d.data().status||"active"}</span><code>${d.id}</code><button data-reset="${d.id}">Reset HWID</button></div>`).join("") || "No licenses.";
    $("licenseList").querySelectorAll("[data-reset]").forEach(b=>b.onclick=async()=>{await call("adminResetDevice")({licenseId:b.dataset.reset});});
  }));
  unsubscribers.push(onSnapshot(collection(db,"buttonConfigs"), snap => {
    $("buttonCount").textContent=snap.size;
    $("buttonList").innerHTML=snap.docs.map(d=>`<div class="listitem"><span>${escapeHtml(d.data().title||d.id)} · ${escapeHtml(d.data().tier||"basic")}</span><code>${d.id}</code></div>`).join("")||"No buttons.";
  }));
  unsubscribers.push(onSnapshot(collection(db,"packages"), snap => {
    $("packageCount").textContent=snap.size;
    $("packageList").innerHTML=snap.docs.map(d=>`<div class="listitem"><span>${escapeHtml(d.data().title||d.id)}</span><b>${escapeHtml(d.data().price||"")}</b></div>`).join("")||"No packages.";
  }));
  unsubscribers.push(onSnapshot(doc(db,"publicConfig","main"), snap => {
    const c=snap.data()||{};
    $("maintenance").checked=!!c.maintenance;
    $("maintStatus").textContent=c.maintenance?"Maintenance is ON":"Maintenance is OFF";
    $("shortenerUrl").value=c.freeKeyShortenerUrl||"";
    $("telegramUrl").value=c.telegramUrl||"";
    $("websiteUrl").value=c.websiteUrl||"";
    $("channelUrl").value=c.channelUrl||"";
  }));
}
function escapeHtml(s){return String(s).replace(/[&<>"']/g,c=>({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"}[c]));}

$("createKey").onclick=async()=>{
  $("newKey").textContent="Generating…";
  try{
    const r=await call("adminCreateLicense")({tier:$("keyTier").value,days:Number($("keyDays").value),master:$("masterKey").checked});
    $("newKey").textContent="Copy this key now: "+r.data.key;
  }catch(e){$("newKey").textContent=e.message;}
};
$("maintenance").onchange=async e=>{
  try{await call("adminSetMaintenance")({enabled:e.target.checked,message:"MHX PANEL maintenance"});}
  catch(err){e.target.checked=!e.target.checked;alert(err.message);}
};
$("saveButton").onclick=async()=>{
  $("buttonMessage").textContent="Saving…";
  try{
    await call("adminUpsertButton")({id:$("buttonId").value.trim(),config:{
      title:$("buttonTitle").value,tier:$("buttonTier").value,storagePath:$("storagePath").value,
      targetRelativePath:$("targetPath").value,sha256:$("fileHash").value,
      autoRestoreSeconds:Number($("restoreSeconds").value),enabled:$("buttonEnabled").checked
    }});
    $("buttonMessage").textContent="Saved.";
  }catch(e){$("buttonMessage").textContent=e.message;}
};
$("savePackage").onclick=async()=>{
  try{
    await call("adminUpsertPackage")({id:$("packageId").value.trim(),package:{
      title:$("packageTitle").value,days:Number($("packageDays").value),price:$("packagePrice").value,
      description:$("packageDescription").value,enabled:$("packageEnabled").checked
    }});
    $("packageMessage").textContent="Saved.";
  }catch(e){$("packageMessage").textContent=e.message;}
};
$("saveSettings").onclick=async()=>{
  try{
    // Direct client writes are blocked by rules; route config writes through an admin callable in production.
    $("settingsMessage").textContent="Add an adminUpsertPublicConfig callable before enabling this form. Direct writes are intentionally blocked by Firestore rules.";
  }catch(e){$("settingsMessage").textContent=e.message;}
};
$("publishVersion").onclick=async()=>{
  $("updateMessage").textContent="Version publishing requires the adminUpsertVersion callable; it is intentionally not client-writable in this starter.";
};

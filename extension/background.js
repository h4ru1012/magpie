// Sends a link to the running Magpie app, which listens on this computer only.
const ADDRESS = "http://127.0.0.1:47813/add";

async function send(link, tab) {
  let mark = "!", why = "까치가 켜져 있지 않습니다. 까치를 켜고 설정에서 '브라우저 확장에서 받기'를 켜 주세요";
  if (!/^https?:/.test(link || "")) why = "이 페이지는 받을 수 없습니다";
  else try {
    const r = await fetch(ADDRESS, { method: "POST", body: link });
    if (r.ok) { mark = "✓"; why = "까치로 보냈습니다"; }
  } catch (e) { /* not running */ }
  const tabId = tab && tab.id >= 0 ? tab.id : undefined;
  chrome.action.setBadgeBackgroundColor({ color: mark === "✓" ? "#2E7D32" : "#C62828" });
  chrome.action.setBadgeText({ text: mark, tabId });
  chrome.action.setTitle({ title: why, tabId });
  setTimeout(() => {
    chrome.action.setBadgeText({ text: "", tabId }).catch(() => {});
  }, 4000);
}

chrome.runtime.onInstalled.addListener(() => {
  chrome.contextMenus.create({ id: "link", title: "이 링크를 까치로 받기", contexts: ["link"] });
  chrome.contextMenus.create({ id: "page", title: "이 페이지를 까치로 받기", contexts: ["page", "video", "image", "audio"] });
});
chrome.contextMenus.onClicked.addListener((info, tab) => send(info.menuItemId === "link" ? info.linkUrl : info.pageUrl, tab));
chrome.action.onClicked.addListener((tab) => send(tab.url, tab));

// SPDX-License-Identifier: Apache-2.0
"use strict";
const explanations = {
  FOCUS: "A global Focus rule blocks this address.",
  QUOTA: "All profiles have used today's shared allowance.",
  SCHEDULE: "This site is currently scheduled off.",
  CLOCK: "Verified time is required. Sync time in Diagnostics.",
  EXTERNAL: "Opening external responses is disabled.",
  SITE: "This address matches the built-in blocklist.",
  TERMS: "This address or search contains a restricted term.",
  UNSAFE: "This search would turn strict filtering off.",
  SHORTS: "Short videos are disabled across all profiles.",
  REELS: "Reels are disabled across all profiles.",
  TIKTOK: "This video feed is disabled across all profiles.",
  WAITING: "The shield is reconnecting. Try again shortly.",
  SCHEME: "Opening another app is disabled.",
  INVALID: "Ribat could not verify the address."
};
const reason = location.hash.slice(1);
if (Object.hasOwn(explanations, reason)) document.getElementById("why").textContent = explanations[reason];
document.getElementById("back").onclick = () => {
  if (history.length > 1) history.back();
  else location.replace("about:blank");
};

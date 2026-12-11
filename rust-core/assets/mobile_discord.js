/*
 * Tuffcord Mobile App Navigation & Gesture Controller
 * Makes Discord Web behave cleanly like the Discord Mobile App:
 *  - Clean 3-pane state machine via html[data-tc-pane="channels" | "chat" | "members"]
 *  - Hooks history.pushState/replaceState AND DM/Channel taps -> opens "chat" immediately
 *  - Native swipe gestures: right -> open channels / close members; left -> close channels / open members
 *  - Bottom Discord Mobile Navigation Bar (hidden when inside chat so typing & Send stay unobstructed)
 *  - Top header Back button & Members button injection
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
(function () {
    function bootMobile() {
        const ROOT = document.documentElement;
        if (!ROOT) {
            setTimeout(bootMobile, 25);
            return;
        }
        if (window.__TUFFCORD_MOBILE_CONTROLLER_READY__) return;
        window.__TUFFCORD_MOBILE_CONTROLLER_READY__ = true;

        function initialPane() {
            const p = location.pathname || "";
            const parts = p.split("/").filter(Boolean);
            if (parts[0] === "channels" && parts.length >= 3) {
                return "chat";
            }
            return "channels";
        }

        function syncDockActiveState(pane) {
            const dock = document.getElementById("tc-mob-dock");
            if (!dock) return;
            dock.setAttribute("data-pane", pane);
        }

        function setPane(next) {
            if (next !== "channels" && next !== "chat" && next !== "members") return;
            const root = document.documentElement;
            if (root) root.setAttribute("data-tc-pane", next);
            syncDockActiveState(next);
        }

        function getPane() {
            const root = document.documentElement;
            return (root && root.getAttribute("data-tc-pane")) || "channels";
        }

        setPane(initialPane());

        function isAnyModalOpen() {
            return Boolean(
                document.getElementById("tuffcord-quick-drawer")?.classList.contains("open") ||
                document.getElementById("tuffcord-settings-backdrop") ||
                document.querySelector('[role="dialog"], [class*="standardSidebarView_"], [class*="layer_"] [class*="focusLock_"]')
            );
        }

        // Native Android swipe handler called from MainActivity.kt GestureDetector
        window.__tuffcordMobileGesture = function (dir) {
            const quickOpen = document.getElementById("tuffcord-quick-drawer")?.classList.contains("open");
            if (quickOpen) {
                if (dir === "up") {
                    document.getElementById("tc-qd-close")?.click();
                }
                return true;
            }
            if (isAnyModalOpen()) return false;

            const pane = getPane();
            if (dir === "right") {
                if (pane === "members") {
                    setPane("chat");
                    return true;
                }
                if (pane === "chat") {
                    setPane("channels");
                    return true;
                }
            } else if (dir === "left") {
                if (pane === "channels") {
                    setPane("chat");
                    return true;
                }
                if (pane === "chat") {
                    setPane("members");
                    return true;
                }
            }
            return false;
        };

        // Native Android Back button handler called from MainActivity.kt onBackPressed()
        window.__tuffcordMobileBack = function () {
            const quick = document.getElementById("tuffcord-quick-drawer");
            if (quick && quick.classList.contains("open")) {
                document.getElementById("tc-qd-close")?.click();
                return true;
            }
            const settingsModal = document.getElementById("tuffcord-settings-backdrop");
            if (settingsModal) {
                settingsModal.remove();
                return true;
            }
            const closeModalBtn = document.querySelector(
                '[class*="closeButton_"], [aria-label="Close"], [aria-label="Schließen"]'
            );
            if (closeModalBtn && isAnyModalOpen()) {
                closeModalBtn.click();
                return true;
            }
            const pane = getPane();
            if (pane === "members") {
                setPane("chat");
                return true;
            }
            if (pane === "chat") {
                setPane("channels");
                return true;
            }
            return false;
        };

        // Auto-open chat whenever a DM row, server channel, or Friend item is tapped!
        function handleNavTap(ev) {
            const target = ev.target;
            if (!(target instanceof Element)) return;

            const inSidebar = target.closest('[class*="sidebarList_"], nav[class*="privateChannels_"]');
            if (inSidebar) {
                // Ignore search inputs, close-DM X icons, create-DM +, or mute/settings buttons
                if (target.closest('input, textarea, [class*="searchBar_"], [class*="closeButton_"], [class*="closeIcon_"], [aria-label*="Close DM"], [aria-label*="Create DM"], [aria-label*="Settings"], [aria-label*="Einstellungen"]')) {
                    return;
                }
                const isCategoryHeader = target.closest('[class*="containerDefault_"] [class*="mainContent_"]') && !target.closest('a[href]');
                const isChannelOrDm = target.closest(
                    'a[href*="/channels/"], [data-list-item-id*="channels"], [data-list-item-id*="private-channels"], [class*="channel_"], [class*="dm_"], [class*="link_"], [class*="interactive_"]'
                );
                if (isChannelOrDm && !isCategoryHeader) {
                    setTimeout(() => setPane("chat"), 40);
                    setTimeout(() => setPane("chat"), 200);
                    return;
                }
            }

            // "Friends" row inside DM list
            if (inSidebar && target.closest('[data-list-item-id*="friends"], a[href="/channels/@me"]')) {
                setTimeout(() => setPane("chat"), 60);
                return;
            }

            // "Message" CTA on a profile modal
            if (target.closest('[role="dialog"] button[class*="colorBrand_"], [class*="userProfileOuter_"] button')) {
                setTimeout(() => setPane("chat"), 150);
            }
        }
        document.addEventListener("click", handleNavTap, true);

        // Hook React Router pushState/replaceState for instant 0ms switch when any DM or channel route opens
        let lastHref = location.href;
        function checkRouteChange() {
            if (location.href !== lastHref) {
                const prev = lastHref;
                lastHref = location.href;
                if (location.pathname.split("/").filter(Boolean).length >= 3 && prev !== lastHref) {
                    setPane("chat");
                }
            }
        }
        try {
            const origPush = history.pushState.bind(history);
            const origReplace = history.replaceState.bind(history);
            history.pushState = function () {
                const r = origPush.apply(history, arguments);
                setTimeout(checkRouteChange, 0);
                return r;
            };
            history.replaceState = function () {
                const r = origReplace.apply(history, arguments);
                setTimeout(checkRouteChange, 0);
                return r;
            };
        } catch (_) {}
        window.addEventListener("popstate", checkRouteChange);
        setInterval(checkRouteChange, 250);

        // Keep clean top-left Back button & top-right Members button in Discord's chat/friends header
        function ensureHeaderNavButtons() {
            const titleBars = document.querySelectorAll('[class*="page_"] section[class*="title_"], [class*="chat_"] > section[class*="title_"]');
            titleBars.forEach(bar => {
                if (!bar.querySelector("#tc-mob-back-btn")) {
                    const backBtn = document.createElement("button");
                    backBtn.id = "tc-mob-back-btn";
                    backBtn.type = "button";
                    backBtn.title = "Channels & DMs";
                    backBtn.innerHTML = "&#8592;";
                    backBtn.onclick = (e) => {
                        e.stopPropagation();
                        setPane(getPane() === "channels" ? "chat" : "channels");
                    };
                    bar.insertBefore(backBtn, bar.firstChild);
                }
                const toolbar = bar.querySelector('[class*="toolbar_"]');
                if (toolbar && !toolbar.querySelector("#tc-mob-members-btn")) {
                    const memBtn = document.createElement("button");
                    memBtn.id = "tc-mob-members-btn";
                    memBtn.type = "button";
                    memBtn.title = "Members";
                    memBtn.innerHTML = "&#128101;";
                    memBtn.onclick = (e) => {
                        e.stopPropagation();
                        setPane(getPane() === "members" ? "chat" : "members");
                    };
                    toolbar.appendChild(memBtn);
                }
            });
        }

        // Mount Discord Mobile style bottom tab dock (visible on Channels/DMs list, hidden inside Chat)
        function ensureMobileDock() {
            if (!document.body || document.getElementById("tc-mob-dock")) return;
            const dock = document.createElement("nav");
            dock.id = "tc-mob-dock";
            dock.setAttribute("data-pane", getPane());
            dock.innerHTML = `
                <button type="button" class="tc-dock-item" data-act="dms">
                    <span class="tc-dock-ico">&#128172;</span>
                    <span class="tc-dock-lbl">Messages</span>
                </button>
                <button type="button" class="tc-dock-item" data-act="chat">
                    <span class="tc-dock-ico">&#9993;</span>
                    <span class="tc-dock-lbl">Open Chat</span>
                </button>
                <button type="button" class="tc-dock-item" data-act="settings">
                    <span class="tc-dock-ico">&#9881;</span>
                    <span class="tc-dock-lbl">Settings</span>
                </button>
                <button type="button" class="tc-dock-item" data-act="tuffcord">
                    <span class="tc-dock-ico">&#10024;</span>
                    <span class="tc-dock-lbl">Tuffcord</span>
                </button>
            `;
            dock.querySelector('[data-act="dms"]').onclick = () => {
                const homeBtn = document.querySelector('[data-list-item-id="guildsnav___home"], a[href="/channels/@me"]');
                if (homeBtn) homeBtn.click();
                setPane("channels");
            };
            dock.querySelector('[data-act="chat"]').onclick = () => setPane("chat");
            dock.querySelector('[data-act="settings"]').onclick = () => {
                const gear = document.querySelector('button[aria-label="User Settings"], button[aria-label="Benutzereinstellungen"]');
                if (gear) gear.click();
            };
            dock.querySelector('[data-act="tuffcord"]').onclick = () => {
                window.__tuffcordOpenSettings && window.__tuffcordOpenSettings();
            };
            document.body.appendChild(dock);
        }

        setInterval(() => {
            ensureHeaderNavButtons();
            ensureMobileDock();
        }, 400);
    }

    bootMobile();
})();

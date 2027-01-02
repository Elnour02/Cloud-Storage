import { getBrowserPath } from "/static/files-navigation.js";

// One list is shown at a time: loading a new one aborts the previous list request and its thumbnail requests
let thumbnailObserver = null;
let fileListRequestController = null;
const activeThumbnailRequests = new Map();

// Thumbnails are fetched with fetch() instead of <img src> so they can be aborted when the list changes. They are
// shown through object URLs, which must be revoked to free the image data
function cancelThumbnailRequests(fileListBody) {
    fileListBody?.querySelectorAll("img[data-thumbnail-src], img[src]").forEach((thumbnail) => {
        if (!(thumbnail instanceof HTMLImageElement))
            return;
        thumbnail.removeAttribute("src");
        thumbnail.classList.remove("thumbnail-loaded");
        thumbnail.parentElement?.classList.remove("thumbnail-loaded");
        delete thumbnail.dataset.thumbnailSrc;
    });
    activeThumbnailRequests.forEach((request, thumbnail) => {
        request.controller.abort();
        if (request.objectUrl)
            URL.revokeObjectURL(request.objectUrl);
        thumbnail.removeAttribute("src");
        thumbnail.classList.remove("thumbnail-loaded");
        thumbnail.parentElement?.classList.remove("thumbnail-loaded");
    });
    activeThumbnailRequests.clear();
}

function finishThumbnailRequest(thumbnail) {
    const request = activeThumbnailRequests.get(thumbnail);
    if (request?.objectUrl)
        URL.revokeObjectURL(request.objectUrl);
    activeThumbnailRequests.delete(thumbnail);
}

function disconnectThumbnailObserver(fileListBody) {
    cancelThumbnailRequests(fileListBody);
    thumbnailObserver?.disconnect();
    thumbnailObserver = null;
}

// A row's thumbnail is requested only once the row scrolls into view; until then its URL waits in
// data-thumbnail-src
function observeVisibleThumbnails(fileListBody) {
    thumbnailObserver = new IntersectionObserver((entries, observer) => {
        for (const entry of entries) {
            if (!entry.isIntersecting || !(entry.target instanceof HTMLElement) || !entry.target.isConnected)
                continue;

            entry.target.querySelectorAll("img[data-thumbnail-src]").forEach((thumbnail) => {
                const source = thumbnail.dataset.thumbnailSrc;
                if (source && entry.target.isConnected) {
                    const controller = new AbortController();
                    activeThumbnailRequests.set(thumbnail, { controller, objectUrl: null });
                    fetch(source, { signal: controller.signal })
                        .then((response) => {
                            if (!response.ok)
                                throw new Error(`Thumbnail request failed with status ${response.status}`);
                            return response.blob();
                        })
                        .then((blob) => {
                            if (!thumbnail.isConnected)
                                return;
                            const request = activeThumbnailRequests.get(thumbnail);
                            if (!request || request.controller.signal.aborted)
                                return;
                            const objectUrl = URL.createObjectURL(blob);
                            request.objectUrl = objectUrl;
                            thumbnail.src = objectUrl;
                        })
                        .catch((error) => {
                            if (error instanceof DOMException && error.name === "AbortError")
                                return;
                            if (thumbnail.isConnected)
                                console.error("Unable to load thumbnail:", error);
                        });
                }
                delete thumbnail.dataset.thumbnailSrc;
            });
            observer.unobserve(entry.target);
        }
    }, { root: fileListBody });

    fileListBody.querySelectorAll(".file-row").forEach((row) => {
        if (row.querySelector("img[data-thumbnail-src]"))
            thumbnailObserver.observe(row);
    });
}

export function closeFileActionsMenu(menu) {
    if (typeof menu.hidePopover === "function" && menu.matches(":popover-open"))
        menu.hidePopover();

    menu.hidden = true;
    menu.style.removeProperty("--menu-top");
    menu.style.removeProperty("--menu-left");
    menu.style.removeProperty("--menu-max-height");
    menu.style.removeProperty("--menu-max-width");
    menu.previousElementSibling?.setAttribute("aria-expanded", "false");
}

// Types the preview page can show; other files are downloaded when opened
export function isPreviewableMimeType(mimeType) {
    return typeof mimeType === "string" && (
        mimeType.startsWith("image/") ||
        mimeType.startsWith("video/") ||
        mimeType.startsWith("text/") ||
        mimeType === "application/pdf"
    );
}

// The URL format is described in preview.js
export function getPreviewPath(file, parentFolderId) {
    return `/preview/${encodeURIComponent(file.name)}-${encodeURIComponent(file.id)}/${parentFolderId}`;
}

function formatFileSize(size) {
    if (size < 1024)
        return `${size} B`;
    if (size < 1024 * 1024)
        return `${(size / 1024).toFixed(1)} KB`;
    if (size < 1024 * 1024 * 1024)
        return `${(size / (1024 * 1024)).toFixed(1)} MB`;
    return `${(size / (1024 * 1024 * 1024)).toFixed(1)} GB`;
}

// Saves where to come back to before leaving for the preview page (see restorePreviewReturnPosition)
function openFilePreview(file, currentPathSegments, row) {
    const parentFolderId = currentPathSegments.at(-1)?.id ?? "root";
    const fileListBody = row.closest(".file-list-body");
    try {
        sessionStorage.setItem("filePreviewReturn", JSON.stringify({
            fileId: file.id,
            path: getBrowserPath(currentPathSegments),
            scrollTop: fileListBody instanceof HTMLElement ? fileListBody.scrollTop : 0
        }));
    }
    catch (error) {
        console.error("Unable to save the file preview return location:", error);
    }
    window.location.assign(getPreviewPath(file, parentFolderId));
}

function openFile(file, currentPathSegments, row) {
    if (isPreviewableMimeType(file.mimeType))
        openFilePreview(file, currentPathSegments, row);
    else
        window.location.assign(`/api/files/${encodeURIComponent(file.id)}/download`);
}

function createFileIcon() {
    const icon = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    icon.setAttribute("viewBox", "0 0 24 24");
    icon.setAttribute("aria-hidden", "true");
    icon.classList.add("item-icon", "file-icon");

    const iconPath = document.createElementNS("http://www.w3.org/2000/svg", "path");
    iconPath.setAttribute("d", "M6 3h8l5 5v13H6z");
    icon.append(iconPath);

    const fileDetails = document.createElementNS("http://www.w3.org/2000/svg", "path");
    fileDetails.setAttribute("d", "M14 3v5h5M9 12h7M9 15h7M9 18h4");
    icon.append(fileDetails);
    return icon;
}

function createVideoThumbnail(thumbnailSrc) {
    const wrapper = document.createElement("span");
    wrapper.className = "video-thumbnail-wrapper";
    wrapper.setAttribute("aria-hidden", "true");

    const thumbnail = document.createElement("img");
    thumbnail.className = "image-thumbnail video-thumbnail";
    thumbnail.alt = "";
    thumbnail.loading = "lazy";
    thumbnail.decoding = "async";
    thumbnail.draggable = false;
    thumbnail.dataset.thumbnailSrc = thumbnailSrc;

    thumbnail.addEventListener("load", () => {
        thumbnail.classList.add("thumbnail-loaded");
        wrapper.classList.add("thumbnail-loaded");
        finishThumbnailRequest(thumbnail);
    }, { once: true });
    const fallbackToFileIcon = () => {
        if (!wrapper.isConnected)
            return;
        finishThumbnailRequest(thumbnail);
        wrapper.replaceWith(createFileIcon());
    };

    thumbnail.addEventListener("error", fallbackToFileIcon, { once: true });

    const playIcon = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    playIcon.classList.add("video-play-icon");
    playIcon.setAttribute("viewBox", "0 0 24 24");
    playIcon.setAttribute("aria-hidden", "true");
    const playPath = document.createElementNS("http://www.w3.org/2000/svg", "path");
    playPath.setAttribute("d", "M8 5.5v13l10-6.5z");
    playIcon.append(playPath);

    wrapper.append(thumbnail, playIcon);
    return wrapper;
}

function createImageThumbnail(thumbnailSrc) {
    const thumbnail = document.createElement("img");
    thumbnail.className = "item-icon image-thumbnail";
    thumbnail.alt = "";
    thumbnail.loading = "lazy";
    thumbnail.decoding = "async";
    thumbnail.draggable = false;
    thumbnail.dataset.thumbnailSrc = thumbnailSrc;
    thumbnail.addEventListener("load", () => {
        thumbnail.classList.add("thumbnail-loaded");
        finishThumbnailRequest(thumbnail);
    }, { once: true });
    thumbnail.addEventListener("error", () => {
        finishThumbnailRequest(thumbnail);
        thumbnail.replaceWith(createFileIcon());
    }, { once: true });
    return thumbnail;
}

function createSvgIcon(pathData, classNames) {
    const icon = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    icon.setAttribute("viewBox", "0 0 24 24");
    icon.setAttribute("aria-hidden", "true");
    icon.classList.add(...classNames);
    const iconPath = document.createElementNS("http://www.w3.org/2000/svg", "path");
    iconPath.setAttribute("d", pathData);
    icon.append(iconPath);
    return icon;
}

// thumbnailSrc is where an image or video's thumbnail is fetched from; other files get the plain file icon
function createItemIcon(file, thumbnailSrc) {
    if (file.isDirectory)
        return createSvgIcon("M3 6.5A1.5 1.5 0 0 1 4.5 5h5l2 2h8A1.5 1.5 0 0 1 21 8.5v9a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 17.5z", ["item-icon", "folder-icon"]);
    if (file.mimeType.startsWith("image/"))
        return createImageThumbnail(thumbnailSrc);
    if (file.mimeType.startsWith("video/"))
        return createVideoThumbnail(thumbnailSrc);
    return createFileIcon();
}

function createNameCell(file, thumbnailSrc) {
    const nameCell = document.createElement("span");
    nameCell.className = "file-name";
    nameCell.setAttribute("role", "cell");

    const fileName = document.createElement("span");
    fileName.textContent = file.name;
    nameCell.append(createItemIcon(file, thumbnailSrc), fileName);
    return nameCell;
}

function createDateCell(dateValue) {
    const dateCell = document.createElement("span");
    dateCell.className = "file-detail";
    dateCell.setAttribute("role", "cell");
    const date = new Date(dateValue);
    const isValidDate = !Number.isNaN(date.getTime());
    const fullDate = isValidDate
        ? new Intl.DateTimeFormat(undefined, { dateStyle: "medium" }).format(date)
        : "Unknown";
    const monthYearDate = isValidDate
        ? new Intl.DateTimeFormat(undefined, { month: "short", year: "numeric" }).format(date)
        : "Unknown";

    const fullDateLabel = document.createElement("span");
    fullDateLabel.className = "file-detail-date-full";
    fullDateLabel.textContent = fullDate;
    const monthYearLabel = document.createElement("span");
    monthYearLabel.className = "file-detail-date-month-year";
    monthYearLabel.textContent = monthYearDate;
    dateCell.append(fullDateLabel, monthYearLabel);
    return dateCell;
}

function createSizeCell(size) {
    const sizeCell = document.createElement("span");
    sizeCell.className = "file-detail";
    sizeCell.setAttribute("role", "cell");
    sizeCell.textContent = formatFileSize(size);
    return sizeCell;
}

// The "..." button and its menu. Each action is { label, icon (SVG path data), destructive, run }
function createActionsCell(file, actions) {
    const actionsCell = document.createElement("span");
    actionsCell.className = "file-row-action-cell";
    actionsCell.setAttribute("role", "cell");

    const actionsButton = document.createElement("button");
    actionsButton.className = "file-row-actions";
    actionsButton.type = "button";
    actionsButton.setAttribute("aria-label", `More options for ${file.name}`);
    actionsButton.setAttribute("aria-haspopup", "true");
    actionsButton.setAttribute("aria-expanded", "false");

    const actionsIcon = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    actionsIcon.setAttribute("viewBox", "0 0 24 24");
    actionsIcon.setAttribute("aria-hidden", "true");
    for (const x of [5, 12, 19]) {
        const dot = document.createElementNS("http://www.w3.org/2000/svg", "circle");
        dot.setAttribute("cx", String(x));
        dot.setAttribute("cy", "12");
        dot.setAttribute("r", "1.5");
        actionsIcon.append(dot);
    }
    actionsButton.append(actionsIcon);

    const actionsMenu = document.createElement("div");
    actionsMenu.className = "new-menu file-row-actions-menu";
    actionsMenu.setAttribute("aria-label", `Actions for ${file.name}`);
    // As a popover the menu is drawn above everything else, so the scrolling list cannot clip it; it is placed
    // with --menu-top and --menu-left
    actionsMenu.setAttribute("popover", "manual");
    actionsMenu.hidden = true;

    for (const action of actions) {
        const option = document.createElement("button");
        option.className = `new-menu-option file-row-actions-option${action.destructive ? " is-destructive" : ""}`;
        option.type = "button";
        const optionLabel = document.createElement("span");
        optionLabel.textContent = action.label;
        option.append(createSvgIcon(action.icon, ["new-menu-icon"]), optionLabel);
        option.addEventListener("click", (event) => {
            event.stopPropagation();
            closeFileActionsMenu(actionsMenu);
            actionsButton.focus();
            action.run?.();
        });
        actionsMenu.append(option);
    }

    actionsButton.addEventListener("click", () => {
        const isOpen = !actionsMenu.hidden;
        const fileList = actionsCell.closest(".file-list-body");
        fileList?.querySelectorAll(".file-row-actions-menu").forEach(closeFileActionsMenu);
        if (!isOpen) {
            actionsMenu.hidden = false;

            // Measured against the visual viewport, so the menu stays on screen on a zoomed-in phone. It opens
            // below the button, or above it when there is more room there, and is kept within the screen edges
            const viewport = window.visualViewport;
            const viewportLeft = viewport?.offsetLeft ?? 0;
            const viewportTop = viewport?.offsetTop ?? 0;
            const viewportWidth = viewport?.width ?? window.innerWidth;
            const viewportHeight = viewport?.height ?? window.innerHeight;
            const margin = 8;
            const gap = 8;
            const buttonBounds = actionsButton.getBoundingClientRect();
            actionsMenu.style.setProperty("--menu-max-width", `${viewportWidth - margin * 2}px`);
            actionsMenu.style.setProperty("--menu-max-height", `${viewportHeight - margin * 2}px`);
            actionsMenu.style.setProperty("--menu-top", `${viewportTop + margin}px`);
            actionsMenu.style.setProperty("--menu-left", `${viewportLeft + margin}px`);

            if (typeof actionsMenu.showPopover === "function")
                actionsMenu.showPopover();

            // The menu has to be visible to measure it, so it is shown at the screen corner first and then moved
            const menuBounds = actionsMenu.getBoundingClientRect();
            const availableBelow = viewportTop + viewportHeight - margin - buttonBounds.bottom - gap;
            const availableAbove = buttonBounds.top - gap - viewportTop - margin;
            const opensAbove = menuBounds.height > availableBelow && availableAbove > availableBelow;
            const maxTop = viewportTop + viewportHeight - margin - menuBounds.height;
            const top = Math.min(Math.max(opensAbove ? buttonBounds.top - menuBounds.height - gap : buttonBounds.bottom + gap, viewportTop + margin), maxTop);
            const maxLeft = viewportLeft + viewportWidth - margin - menuBounds.width;
            const left = Math.min(Math.max(buttonBounds.right - menuBounds.width, viewportLeft + margin), maxLeft);
            actionsMenu.style.setProperty("--menu-top", `${top}px`);
            actionsMenu.style.setProperty("--menu-left", `${left}px`);
        }
        actionsMenu.hidden = isOpen;
        actionsButton.setAttribute("aria-expanded", String(!isOpen));
    });

    actionsCell.append(actionsButton, actionsMenu);
    return actionsCell;
}

// Sends a bodyless request to a trash endpoint. Returns true on success; on a 401 it goes to the sign-in page
async function sendTrashRequest(method, endpoint) {
    const response = await fetch(endpoint, method === "POST"
        ? { method, headers: { "Content-Type": "application/json" }, body: "{}" }
        : { method });
    if (response.status === 401) {
        window.location.href = "/";
        return false;
    }
    if (!response.ok)
        throw new Error((await response.text()) || `Request failed with status ${response.status}`);
    return true;
}

const ICON_DETAILS = "M12 16v-4m0-4h.01M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0";
const ICON_RENAME = "m16 4 4 4M4 20l4-.8L19.5 7.7a2.1 2.1 0 0 0-3-3L5 16.2 4 20z";
const ICON_MOVE = "M5 12h14m-6-6 6 6-6 6M5 6v12";
const ICON_DOWNLOAD = "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4m4-5 5 5 5-5m-5 5V3";
const ICON_TRASH = "M3 6h18m-2 0-1 14H6L5 6m4 0V4h6v2m-5 4v6m4-6v6";
const ICON_RESTORE = "M3 12a9 9 0 1 0 3-6.7L3 8m0-5v5h5";

function createFileRow(file, currentPathSegments, navigateToPath, openRenameDialog, handlers) {
    const row = document.createElement("div");
    row.className = "file-row";
    row.setAttribute("role", "row");
    row.dataset.fileId = file.id;
    row.tabIndex = 0;
    const rowAction = file.isDirectory ? "Open folder" : isPreviewableMimeType(file.mimeType) ? "View file" : "Download file";
    row.setAttribute("aria-label", `${rowAction} ${file.name}`);
    const filePath = [...currentPathSegments, { name: file.name, id: file.id }];
    row.addEventListener("click", (event) => {
        if (event.target instanceof Element && event.target.closest("button"))
            return;
        if (file.isDirectory)
            navigateToPath(filePath);
        else
            openFile(file, currentPathSegments, row);
    });
    row.addEventListener("keydown", (event) => {
        if (event.target !== row)
            return;
        if (event.key === "Enter" || event.key === " ") {
            event.preventDefault();
            if (file.isDirectory)
                navigateToPath(filePath);
            else {
                openFile(file, currentPathSegments, row);
            }
        }
    });

    const actionsCell = createActionsCell(file, [
        { label: "Details", icon: ICON_DETAILS },
        { label: "Rename", icon: ICON_RENAME, run: () => openRenameDialog(file) },
        { label: "Move", icon: ICON_MOVE },
        { label: "Download", icon: ICON_DOWNLOAD, run: () => window.location.assign(`/api/files/${encodeURIComponent(file.id)}/download`) },
        {
            label: "Move to trash",
            icon: ICON_TRASH,
            destructive: true,
            run: async () => {
                try {
                    if (await sendTrashRequest("DELETE", `/api/files/${encodeURIComponent(file.id)}`))
                        handlers.onItemsChanged();
                }
                catch (error) {
                    console.error("Unable to move to trash:", error);
                    handlers.showError(`Unable to move "${file.name}" to the trash`);
                    handlers.onItemsChanged();
                }
            }
        }
    ]);

    const thumbnailSrc = `/api/files/${encodeURIComponent(file.id)}/thumbnail`;
    row.append(createNameCell(file, thumbnailSrc), createDateCell(file.modifiedAt), createSizeCell(file.size), actionsCell);
    return row;
}

function getDaysLeft(expiresAt) {
    const expires = new Date(expiresAt).getTime();
    if (Number.isNaN(expires))
        return null;
    return Math.max(0, Math.ceil((expires - Date.now()) / (24 * 60 * 60 * 1000)));
}

// A trashed item cannot be opened: it can only be restored or deleted permanently
function createTrashRow(file, handlers) {
    const row = document.createElement("div");
    row.className = "file-row trash-row";
    row.setAttribute("role", "row");
    row.dataset.fileId = file.id;

    const daysLeft = getDaysLeft(file.expiresAt);
    const expiryText = daysLeft === null
        ? ""
        : daysLeft === 0
            ? "Deleted permanently today"
            : `Deleted permanently in ${daysLeft} ${daysLeft === 1 ? "day" : "days"}`;
    row.setAttribute("aria-label", `${file.name}${expiryText ? `, ${expiryText.toLowerCase()}` : ""}`);
    if (expiryText)
        row.title = expiryText;

    const restore = async () => {
        try {
            if (await sendTrashRequest("POST", `/api/trash/${encodeURIComponent(file.id)}/restore`))
                handlers.onItemsChanged();
        }
        catch (error) {
            console.error("Unable to restore item:", error);
            handlers.showError(`Unable to restore "${file.name}"`);
            handlers.onItemsChanged();
        }
    };

    const deletePermanently = async () => {
        const confirmed = await handlers.confirm({
            title: "Delete permanently?",
            message: `"${file.name}"${file.isDirectory ? " and everything in it" : ""} will be deleted permanently. This cannot be undone.`,
            confirmLabel: "Delete permanently"
        });
        if (!confirmed)
            return;
        try {
            if (await sendTrashRequest("DELETE", `/api/trash/${encodeURIComponent(file.id)}`))
                handlers.onItemsChanged();
        }
        catch (error) {
            console.error("Unable to delete item permanently:", error);
            handlers.showError(`Unable to delete "${file.name}"`);
            handlers.onItemsChanged();
        }
    };

    const actionsCell = createActionsCell(file, [
        { label: "Restore", icon: ICON_RESTORE, run: restore },
        { label: "Delete permanently", icon: ICON_TRASH, destructive: true, run: deletePermanently }
    ]);

    // Trashed files cannot be opened, so the thumbnail is what tells the user what an image or video is
    const thumbnailSrc = `/api/trash/${encodeURIComponent(file.id)}/thumbnail`;
    row.append(createNameCell(file, thumbnailSrc), createDateCell(file.trashedAt), createSizeCell(file.size), actionsCell);
    return row;
}

function createDirectorySummary(files) {
    const summary = document.createElement("div");
    summary.className = "directory-summary";
    summary.setAttribute("role", "row");

    const itemCount = document.createElement("span");
    itemCount.setAttribute("role", "cell");
    itemCount.textContent = `${files.length} ${files.length === 1 ? "item" : "items"}`;

    const actionSpacer = document.createElement("span");
    actionSpacer.setAttribute("role", "cell");

    const modifiedSpacer = document.createElement("span");
    modifiedSpacer.setAttribute("role", "cell");

    const totalSize = files.reduce((total, file) => total + file.size, 0);
    const size = document.createElement("span");
    size.setAttribute("role", "cell");
    size.textContent = formatFileSize(totalSize);

    summary.append(itemCount, modifiedSpacer, size, actionSpacer);
    return summary;
}

export function showFileListMessage(fileListBody, message) {
    disconnectThumbnailObserver(fileListBody);
    const messageElement = document.createElement("p");
    messageElement.className = "file-list-message";
    messageElement.setAttribute("role", "status");
    messageElement.textContent = message;
    fileListBody.replaceChildren(messageElement);
}

// Back from a preview: restores the list's scroll position, and centers the previewed file if it is out of view
// (previous/next in the preview may have moved to a file further down). The stored entry is used only once
function restorePreviewReturnPosition(fileListBody, browserPath) {
    let returnLocation;
    try {
        const storedReturn = sessionStorage.getItem("filePreviewReturn");
        if (!storedReturn)
            return;
        returnLocation = JSON.parse(storedReturn);
    }
    catch (error) {
        console.error("Unable to read the file preview return location:", error);
        return;
    }

    if (!returnLocation || typeof returnLocation !== "object" || Array.isArray(returnLocation))
        return;
    if (returnLocation.path !== browserPath)
        return;

    try {
        sessionStorage.removeItem("filePreviewReturn");
    }
    catch (error) {
        console.error("Unable to clear the file preview return location:", error);
    }

    if (
        typeof returnLocation.fileId !== "string" ||
        !/^[1-9]\d*$/.test(returnLocation.fileId) ||
        typeof returnLocation.scrollTop !== "number" ||
        !Number.isFinite(returnLocation.scrollTop) ||
        returnLocation.scrollTop < 0
    ) {
        return;
    }

    const row = fileListBody.querySelector(`.file-row[data-file-id="${returnLocation.fileId}"]`);
    if (!(row instanceof HTMLElement))
        return;

    fileListBody.scrollTop = returnLocation.scrollTop;
    const rowBounds = row.getBoundingClientRect();
    const listBounds = fileListBody.getBoundingClientRect();
    if (rowBounds.top < listBounds.top || rowBounds.bottom > listBounds.bottom) {
        fileListBody.scrollTop += rowBounds.top - listBounds.top - (fileListBody.clientHeight - row.offsetHeight) / 2;
    }
}

// Folders first, then by the chosen column; dateKey is the field the date column shows
function sortItems(items, sort, dateKey) {
    if (!sort?.column || !sort?.direction)
        return;
    items.sort((left, right) => {
        if (left.isDirectory !== right.isDirectory)
            return left.isDirectory ? -1 : 1;

        let comparison = 0;
        if (sort.column === "size")
            comparison = left.size - right.size;
        else if (sort.column === "modified")
            comparison = new Date(left[dateKey]).getTime() - new Date(right[dateKey]).getTime();
        else
            comparison = left.name.localeCompare(right.name, undefined, { sensitivity: "base", numeric: true });

        if (comparison === 0)
            comparison = left.name.localeCompare(right.name, undefined, { sensitivity: "base", numeric: true });
        return sort.direction === "desc" ? -comparison : comparison;
    });
}

function isValidListItem(file) {
    return typeof file.name === "string" &&
        typeof file.id === "string" &&
        /^[1-9]\d*$/.test(file.id) &&
        typeof file.size === "number" &&
        typeof file.isDirectory === "boolean" &&
        (file.isDirectory || typeof file.mimeType === "string") &&
        typeof file.modifiedAt === "string";
}

// handlers: { onItemsChanged, showError, confirm } (see files.js)
export async function loadFiles(fileListBody, getCurrentSection, getCurrentPathSegments, navigateToPath, openRenameDialog, getFileSort, handlers) {
    disconnectThumbnailObserver(fileListBody);
    fileListRequestController?.abort();
    fileListRequestController = new AbortController();
    const requestController = fileListRequestController;
    const requestedPathSegments = [...getCurrentPathSegments()];
    const requestedBrowserPath = getBrowserPath(requestedPathSegments);
    showFileListMessage(fileListBody, "");
    try {
        const targetFolderId = requestedPathSegments.at(-1)?.id;
        const apiPath = targetFolderId ? `/api/files/${targetFolderId}` : "/api/files";
        const response = await fetch(apiPath, { signal: requestController.signal });
        if (response.status === 401) {
            window.location.href = "/";
            return;
        }
        if (!response.ok)
            throw new Error(`File request failed with status ${response.status}`);

        const files = await response.json();
        if (!Array.isArray(files))
            throw new Error("The file list response was not an array");

        // The user may have moved to another folder or section while this request was in flight
        if (getCurrentSection() !== "all-files" || getBrowserPath(getCurrentPathSegments()) !== requestedBrowserPath)
            return;

        sortItems(files, getFileSort?.(), "modifiedAt");

        const rows = files.map((file) => {
            if (!isValidListItem(file))
                throw new Error("The file list response contained an invalid item");
            return createFileRow(file, requestedPathSegments, navigateToPath, openRenameDialog, handlers);
        });

        fileListBody.replaceChildren();

        if (rows.length === 0) {
            restorePreviewReturnPosition(fileListBody, requestedBrowserPath);
            showFileListMessage(fileListBody, "There are no files here\nCreate new folder or upload content");
            return;
        }

        fileListBody.append(...rows, createDirectorySummary(files));
        restorePreviewReturnPosition(fileListBody, requestedBrowserPath);
        observeVisibleThumbnails(fileListBody);
    }
    catch (error) {
        if (error instanceof DOMException && error.name === "AbortError")
            return;
        if (getCurrentSection() !== "all-files" || getBrowserPath(getCurrentPathSegments()) !== requestedBrowserPath)
            return;

        console.error("Unable to load user files:", error);
        showFileListMessage(fileListBody, "Unable to load files\nPlease try again later");
    }
    finally {
        if (fileListRequestController === requestController)
            fileListRequestController = null;
    }
}

export async function loadTrash(fileListBody, getCurrentSection, getFileSort, handlers) {
    disconnectThumbnailObserver(fileListBody);
    fileListRequestController?.abort();
    fileListRequestController = new AbortController();
    const requestController = fileListRequestController;
    showFileListMessage(fileListBody, "");
    try {
        const response = await fetch("/api/trash", { signal: requestController.signal });
        if (response.status === 401) {
            window.location.href = "/";
            return;
        }
        if (!response.ok)
            throw new Error(`Trash request failed with status ${response.status}`);

        const trash = await response.json();
        const items = trash?.items;
        const retentionDays = trash?.retentionDays;
        if (!Array.isArray(items) || !Number.isInteger(retentionDays) || retentionDays <= 0)
            throw new Error("The trash response was invalid");

        if (getCurrentSection() !== "trash")
            return;

        handlers.onTrashLoaded?.(items.length);

        if (items.length === 0) {
            const period = retentionDays === 1 ? "1 day" : `${retentionDays} days`;
            showFileListMessage(fileListBody, `The trash is empty\nDeleted files and folders stay here for ${period}`);
            return;
        }

        sortItems(items, getFileSort?.(), "trashedAt");
        const rows = items.map((item) => {
            if (!isValidListItem(item) || typeof item.trashedAt !== "string" || typeof item.expiresAt !== "string")
                throw new Error("The trash response contained an invalid item");
            return createTrashRow(item, handlers);
        });

        fileListBody.replaceChildren(...rows, createDirectorySummary(items));
        observeVisibleThumbnails(fileListBody);
    }
    catch (error) {
        if (error instanceof DOMException && error.name === "AbortError")
            return;
        if (getCurrentSection() !== "trash")
            return;

        console.error("Unable to load trash:", error);
        handlers.onTrashLoaded?.(0);
        showFileListMessage(fileListBody, "Unable to load the trash\nPlease try again later");
    }
    finally {
        if (fileListRequestController === requestController)
            fileListRequestController = null;
    }
}

import { getBrowserPath } from "/static/files-navigation.js";

let thumbnailObserver = null;
let fileListRequestController = null;
const activeThumbnailRequests = new Map();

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

export function isPreviewableMimeType(mimeType) {
    return typeof mimeType === "string" && (
        mimeType.startsWith("image/") ||
        mimeType.startsWith("video/") ||
        mimeType.startsWith("text/") ||
        mimeType === "application/pdf"
    );
}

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

function createVideoThumbnail(file) {
    const wrapper = document.createElement("span");
    wrapper.className = "video-thumbnail-wrapper";
    wrapper.setAttribute("aria-hidden", "true");

    const thumbnail = document.createElement("img");
    thumbnail.className = "image-thumbnail video-thumbnail";
    thumbnail.alt = "";
    thumbnail.loading = "lazy";
    thumbnail.decoding = "async";
    thumbnail.draggable = false;
    thumbnail.dataset.thumbnailSrc = `/api/files/${encodeURIComponent(file.id)}/thumbnail`;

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

function createImageThumbnail(file) {
    const thumbnail = document.createElement("img");
    thumbnail.className = "item-icon image-thumbnail";
    thumbnail.alt = "";
    thumbnail.loading = "lazy";
    thumbnail.decoding = "async";
    thumbnail.draggable = false;
    thumbnail.dataset.thumbnailSrc = `/api/files/${encodeURIComponent(file.id)}/thumbnail`;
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

function createFileRow(file, currentPathSegments, navigateToPath, openRenameDialog) {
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
    const nameCell = document.createElement("span");
    nameCell.className = "file-name";
    nameCell.setAttribute("role", "cell");

    let icon;
    if (file.isDirectory) {
        icon = document.createElementNS("http://www.w3.org/2000/svg", "svg");
        icon.setAttribute("viewBox", "0 0 24 24");
        icon.setAttribute("aria-hidden", "true");
        icon.classList.add("item-icon", "folder-icon");
        const iconPath = document.createElementNS("http://www.w3.org/2000/svg", "path");
        iconPath.setAttribute(
            "d",
            "M3 6.5A1.5 1.5 0 0 1 4.5 5h5l2 2h8A1.5 1.5 0 0 1 21 8.5v9a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 17.5z"
        );
        icon.append(iconPath);
    }
    else if (file.mimeType.startsWith("image/")) {
        icon = createImageThumbnail(file);
    }
    else if (file.mimeType.startsWith("video/")) {
        icon = createVideoThumbnail(file);
    }
    else {
        icon = createFileIcon();
    }

    const fileName = document.createElement("span");
    fileName.textContent = file.name;
    nameCell.append(icon, fileName);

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
    actionsMenu.setAttribute("popover", "manual");
    actionsMenu.hidden = true;

    const fileActions = [
            ["Details", "M12 16v-4m0-4h.01M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0"],
            ["Rename", "m16 4 4 4M4 20l4-.8L19.5 7.7a2.1 2.1 0 0 0-3-3L5 16.2 4 20z"],
            ["Move", "M5 12h14m-6-6 6 6-6 6M5 6v12"],
            ["Download", "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4m4-5 5 5 5-5m-5 5V3"],
            ["Delete", "M3 6h18m-2 0-1 14H6L5 6m4 0V4h6v2m-5 4v6m4-6v6"]
    ];
    for (const [label, pathData] of fileActions) {
        const option = document.createElement("button");
        option.className = `new-menu-option file-row-actions-option${label === "Delete" ? " is-destructive" : ""}`;
        option.type = "button";
        const optionIcon = document.createElementNS("http://www.w3.org/2000/svg", "svg");
        optionIcon.setAttribute("viewBox", "0 0 24 24");
        optionIcon.setAttribute("aria-hidden", "true");
        optionIcon.classList.add("new-menu-icon");
        const optionIconPath = document.createElementNS("http://www.w3.org/2000/svg", "path");
        optionIconPath.setAttribute("d", pathData);
        optionIcon.append(optionIconPath);
        const optionLabel = document.createElement("span");
        optionLabel.textContent = label;
        option.append(optionIcon, optionLabel);
        option.addEventListener("click", (event) => {
            event.stopPropagation();
            closeFileActionsMenu(actionsMenu);
            actionsButton.focus();
            if (label === "Download")
                window.location.assign(`/api/files/${encodeURIComponent(file.id)}/download`);
            else if (label === "Rename")
                openRenameDialog(file);
        });
        actionsMenu.append(option);
    }

    actionsButton.addEventListener("click", () => {
        const isOpen = !actionsMenu.hidden;
        const fileList = actionsCell.closest(".file-list-body");
        fileList?.querySelectorAll(".file-row-actions-menu").forEach(closeFileActionsMenu);
        if (!isOpen) {
            actionsMenu.hidden = false;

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

    const modifiedCell = document.createElement("span");
    modifiedCell.className = "file-detail";
    modifiedCell.setAttribute("role", "cell");
    const modifiedAt = new Date(file.modifiedAt);
    const isValidModifiedAt = !Number.isNaN(modifiedAt.getTime());
    const fullDate = isValidModifiedAt
        ? new Intl.DateTimeFormat(undefined, { dateStyle: "medium" }).format(modifiedAt)
        : "Unknown";
    const monthYearDate = isValidModifiedAt
        ? new Intl.DateTimeFormat(undefined, { month: "short", year: "numeric" }).format(modifiedAt)
        : "Unknown";

    const fullDateLabel = document.createElement("span");
    fullDateLabel.className = "file-detail-date-full";
    fullDateLabel.textContent = fullDate;
    const monthYearLabel = document.createElement("span");
    monthYearLabel.className = "file-detail-date-month-year";
    monthYearLabel.textContent = monthYearDate;
    modifiedCell.append(fullDateLabel, monthYearLabel);

    const sizeCell = document.createElement("span");
    sizeCell.className = "file-detail";
    sizeCell.setAttribute("role", "cell");
    sizeCell.textContent = formatFileSize(file.size);

    row.append(nameCell, modifiedCell, sizeCell, actionsCell);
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

export async function loadFiles(fileListBody, getCurrentSection, getCurrentPathSegments, navigateToPath, openRenameDialog, getFileSort) {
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

        if (getCurrentSection() !== "all-files" || getBrowserPath(getCurrentPathSegments()) !== requestedBrowserPath)
            return;

        const sort = getFileSort?.();
        if (sort?.column && sort?.direction) {
            files.sort((left, right) => {
                if (left.isDirectory !== right.isDirectory)
                    return left.isDirectory ? -1 : 1;

                let comparison = 0;
                if (sort.column === "size")
                    comparison = left.size - right.size;
                else if (sort.column === "modified")
                    comparison = new Date(left.modifiedAt).getTime() - new Date(right.modifiedAt).getTime();
                else
                    comparison = left.name.localeCompare(right.name, undefined, { sensitivity: "base", numeric: true });

                if (comparison === 0)
                    comparison = left.name.localeCompare(right.name, undefined, { sensitivity: "base", numeric: true });
                return sort.direction === "desc" ? -comparison : comparison;
            });
        }

        const rows = files.map((file) => {
            if (
                typeof file.name !== "string" ||
                typeof file.id !== "string" ||
                !/^[1-9]\d*$/.test(file.id) ||
                typeof file.size !== "number" ||
                typeof file.isDirectory !== "boolean" ||
                (!file.isDirectory && typeof file.mimeType !== "string") ||
                typeof file.modifiedAt !== "string"
            ) {
                throw new Error("The file list response contained an invalid item");
            }
            return createFileRow(file, requestedPathSegments, navigateToPath, openRenameDialog);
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

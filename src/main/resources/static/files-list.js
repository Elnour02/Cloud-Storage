import { getBrowserPath } from "/static/files-navigation.js";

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

function openFilePreview(file, currentPathSegments) {
    const parentFolderId = currentPathSegments.at(-1)?.id ?? "root";
    try {
        sessionStorage.setItem("filePreviewReturn", JSON.stringify({
            fileId: file.id,
            path: getBrowserPath(currentPathSegments)
        }));
    }
    catch (error) {
        console.error("Unable to save the file preview return location:", error);
    }
    window.location.assign(getPreviewPath(file, parentFolderId));
}

function openFile(file, currentPathSegments) {
    if (isPreviewableMimeType(file.mimeType))
        openFilePreview(file, currentPathSegments);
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

    const video = document.createElement("video");
    video.className = "image-thumbnail video-thumbnail";
    video.muted = true;
    video.playsInline = true;
    video.preload = "metadata";
    video.draggable = false;

    let thumbnailCreated = false;
    const fallbackToFileIcon = () => {
        if (!wrapper.isConnected)
            return;
        wrapper.replaceWith(createFileIcon());
    };

    video.addEventListener("error", fallbackToFileIcon, { once: true });
    video.addEventListener("loadedmetadata", () => {
        if (Number.isFinite(video.duration) && video.duration > 0)
            video.currentTime = Math.min(1, video.duration / 2);
        else
            video.currentTime = 0;
    }, { once: true });
    const captureThumbnail = () => {
        if (thumbnailCreated || !wrapper.isConnected)
            return;

        thumbnailCreated = true;
        const canvas = document.createElement("canvas");
        canvas.width = 72;
        canvas.height = 72;
        const context = canvas.getContext("2d");
        if (!context) {
            fallbackToFileIcon();
            return;
        }

        try {
            const sourceWidth = video.videoWidth;
            const sourceHeight = video.videoHeight;
            if (sourceWidth === 0 || sourceHeight === 0) {
                fallbackToFileIcon();
                return;
            }

            const scale = Math.max(canvas.width / sourceWidth, canvas.height / sourceHeight);
            const drawWidth = sourceWidth * scale;
            const drawHeight = sourceHeight * scale;
            context.drawImage(
                video,
                (canvas.width - drawWidth) / 2,
                (canvas.height - drawHeight) / 2,
                drawWidth,
                drawHeight
            );
            canvas.toBlob((blob) => {
                if (!blob) {
                    fallbackToFileIcon();
                    return;
                }

                const thumbnail = document.createElement("img");
                thumbnail.className = "image-thumbnail";
                thumbnail.alt = "";
                thumbnail.loading = "lazy";
                thumbnail.decoding = "async";
                thumbnail.draggable = false;
                thumbnail.src = URL.createObjectURL(blob);
                video.replaceWith(thumbnail);
                thumbnail.addEventListener("load", () => URL.revokeObjectURL(thumbnail.src), { once: true });
            }, "image/jpeg", 0.82);
        }
        catch {
            fallbackToFileIcon();
        }
    };
    video.addEventListener("seeked", () => {
        const capturePresentedFrame = () => {
            if (video.readyState < HTMLMediaElement.HAVE_CURRENT_DATA) {
                video.addEventListener("loadeddata", () => {
                    requestAnimationFrame(captureThumbnail);
                }, { once: true });
                return;
            }

            if (typeof video.requestVideoFrameCallback === "function")
                video.requestVideoFrameCallback(captureThumbnail);
            else
                requestAnimationFrame(() => requestAnimationFrame(captureThumbnail));
        };
        capturePresentedFrame();
    }, { once: true });

    const playIcon = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    playIcon.classList.add("video-play-icon");
    playIcon.setAttribute("viewBox", "0 0 24 24");
    playIcon.setAttribute("aria-hidden", "true");
    const playPath = document.createElementNS("http://www.w3.org/2000/svg", "path");
    playPath.setAttribute("d", "M8 5.5v13l10-6.5z");
    playIcon.append(playPath);

    wrapper.append(video, playIcon);
    video.src = `/api/files/${encodeURIComponent(file.id)}/view`;
    return wrapper;
}

function createFileRow(file, currentPathSegments, navigateToPath) {
    const row = document.createElement("div");
    row.className = "file-row";
    row.setAttribute("role", "row");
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
            openFile(file, currentPathSegments);
    });
    row.addEventListener("keydown", (event) => {
        if (event.target !== row)
            return;
        if (event.key === "Enter" || event.key === " ") {
            event.preventDefault();
            if (file.isDirectory)
                navigateToPath(filePath);
            else {
                openFile(file, currentPathSegments);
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
        icon = document.createElement("img");
        icon.className = "item-icon image-thumbnail";
        icon.alt = "";
        icon.loading = "lazy";
        icon.decoding = "async";
        icon.draggable = false;
        icon.addEventListener("error", () => {
            icon.replaceWith(createFileIcon());
        }, { once: true });
        icon.src = `/api/files/${encodeURIComponent(file.id)}/view`;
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
    modifiedCell.textContent = Number.isNaN(modifiedAt.getTime()) ? "Unknown" : new Intl.DateTimeFormat(undefined, { dateStyle: "medium" }).format(modifiedAt);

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
    const messageElement = document.createElement("p");
    messageElement.className = "file-list-message";
    messageElement.setAttribute("role", "status");
    messageElement.textContent = message;
    fileListBody.replaceChildren(messageElement);
}

export async function loadFiles(fileListBody, getCurrentSection, getCurrentPathSegments, navigateToPath) {
    const requestedPathSegments = [...getCurrentPathSegments()];
    const requestedBrowserPath = getBrowserPath(requestedPathSegments);
    try {
        const targetFolderId = requestedPathSegments.at(-1)?.id;
        const apiPath = targetFolderId ? `/api/files/${targetFolderId}` : "/api/files";
        const response = await fetch(apiPath);
        if (response.status === 401) {
            window.location.href = "/";
            return;
        }
        if (!response.ok)
            throw new Error(`File request failed with status ${response.status}`);

        const files = await response.json();
        if (!Array.isArray(files))
            throw new Error("The file list response was not an array");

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
            return createFileRow(file, requestedPathSegments, navigateToPath);
        });

        if (getCurrentSection() !== "all-files" || getBrowserPath(getCurrentPathSegments()) !== requestedBrowserPath)
            return;

        fileListBody.replaceChildren();

        if (rows.length === 0) {
            showFileListMessage(fileListBody, "There are no files here\nCreate new folder or upload content");
            return;
        }

        fileListBody.append(...rows, createDirectorySummary(files));
    }
    catch (error) {
        if (getCurrentSection() !== "all-files" || getBrowserPath(getCurrentPathSegments()) !== requestedBrowserPath)
            return;

        console.error("Unable to load user files:", error);
        showFileListMessage(fileListBody, "Unable to load files\nPlease try again later");
    }
}

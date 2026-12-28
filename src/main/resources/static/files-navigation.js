// URLs of the sections that are not folders
export const sectionPaths = { "trash": "/trash", "shared-with-you": "/shared" };

export function getSectionFromLocation() {
    const section = Object.keys(sectionPaths).find((key) => sectionPaths[key] === window.location.pathname);
    return section ?? "all-files";
}

export function getPathSegmentsFromLocation() {
    const pathname = window.location.pathname;
    if (pathname === "/files" || pathname === "/files/")
        return [];
    if (!pathname.startsWith("/files/"))
        return [];

    try {
        return pathname.slice("/files/".length).split("/").map((encodedSegment) => {
            const separatorIndex = encodedSegment.lastIndexOf("-");
            if (separatorIndex <= 0)
                throw new Error("A folder path segment is missing its ID");

            const name = decodeURIComponent(encodedSegment.slice(0, separatorIndex));
            const id = encodedSegment.slice(separatorIndex + 1);
            if (name.length === 0 || !/^[1-9]\d*$/.test(id))
                throw new Error("A folder path segment is invalid");

            return { name, id };
        });
    }
    catch (error) {
        console.error("Unable to read the current file path:", error);
        return [];
    }
}

export function getBrowserPath(segments) {
    return `/files${segments.map((segment) => `/${encodeURIComponent(segment.name)}-${segment.id}`).join("")}`;
}

export function renderBreadcrumbs(breadcrumbs, currentSection, currentPathSegments, navigateToPath) {
    const sectionLabels = { "shared-with-you": "Shared with you" };
    if (currentSection in sectionLabels) {
        const item = document.createElement("li");
        item.setAttribute("aria-current", "page");

        const label = document.createElement("span");
        label.className = "breadcrumb-current";
        label.textContent = sectionLabels[currentSection];
        item.append(label);
        breadcrumbs.replaceChildren(item);
        return;
    }

    const entries = [
        { name: "All files", path: [] },
        ...currentPathSegments.map((segment, index) => ({
            name: segment.name,
            path: currentPathSegments.slice(0, index + 1)
        }))
    ];

    breadcrumbs.replaceChildren(...entries.map((entry, index) => {
        const item = document.createElement("li");
        const button = document.createElement("button");
        button.className = "breadcrumb-link";
        button.type = "button";
        button.textContent = entry.name;
        button.addEventListener("click", () => navigateToPath(entry.path));
        if (index === entries.length - 1)
            item.setAttribute("aria-current", "page");
        item.append(button);
        return item;
    }));

    const breadcrumbBar = breadcrumbs.parentElement;
    if (breadcrumbBar instanceof HTMLElement)
        breadcrumbBar.scrollLeft = breadcrumbBar.scrollWidth;
}

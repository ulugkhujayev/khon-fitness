import numpy as np
from scipy.spatial import cKDTree



def crossing_pairs(first, second, first_ids, second_ids, lines=None):
    if np.any(first.max((0, 1)) < second.min((0, 1))) or np.any(second.max((0, 1)) < first.min((0, 1))):
        return np.empty((0,2), dtype=int)
    centers = first.mean(1)
    others = second.mean(1)
    radii = np.linalg.norm(first - centers[:, None], axis=2).max(1)
    other_radii = np.linalg.norm(second - others[:, None], axis=2).max(1)
    buckets = np.frexp(other_radii)[1] if len(second) > 2000 else np.zeros(len(second), int)
    pairs = []
    for bucket in np.unique(buckets):
        indices = np.flatnonzero(buckets == bucket)
        neighbors = cKDTree(others[indices]).query_ball_point(centers, radii + other_radii[indices].max())
        counts = np.fromiter(map(len, neighbors), int, count=len(neighbors))
        if counts.any():
            rows = np.repeat(np.arange(len(first)), counts)
            cols = indices[np.concatenate([row for row in neighbors if len(row)]).astype(int)]
            pairs.append((rows, cols))
    if not pairs:
        return np.empty((0,2), dtype=int)
    i, j = (np.concatenate(column) for column in zip(*pairs))
    overlap = ((first[i].max(1) >= second[j].min(1)) & (second[j].max(1) >= first[i].min(1))).all(1)
    i,j=i[overlap],j[overlap]
    adjacent=(first_ids[i,:,None]==second_ids[j,None,:]).any(axis=(1,2))
    first,second=first[i[~adjacent]],second[j[~adjacent]]
    crosses = np.zeros(len(first), bool)
    if lines is not None:
        start = np.zeros((len(first),3))
        end = np.zeros_like(start)
    for segments, triangles in ((first, second), (second, first)):
        side1 = triangles[:, 1] - triangles[:, 0]
        side2 = triangles[:, 2] - triangles[:, 0]
        for k in range(3):
            direction = segments[:, (k + 1) % 3] - segments[:, k]
            relative = segments[:, k] - triangles[:, 0]
            h = np.cross(direction, side2)
            determinant = (side1 * h).sum(1)
            valid = abs(determinant) > 1e-12
            inv = np.divide(1, determinant, out=np.zeros_like(determinant), where=valid)
            u = (relative * h).sum(1) * inv
            q = np.cross(relative, side1)
            v = (direction * q).sum(1) * inv
            along = (side2 * q).sum(1) * inv
            hit = valid & (u > 0) & (v > 0) & (u + v < 1) & (along > 0.0001) & (along < 0.9999)
            if lines is not None and hit.any():
                point = segments[hit,k] + direction[hit]*along[hit,None]
                end[hit] = point
                start[hit & ~crosses] = point[~crosses[hit]]
            crosses |= hit
    if lines is not None and crosses.any():
        lines.append(np.stack([start[crosses],end[crosses]],axis=1))
    return np.column_stack([i[~adjacent][crosses],j[~adjacent][crosses]])


def crossing_count(first, second, first_ids, second_ids):
    return len(crossing_pairs(first, second, first_ids, second_ids))

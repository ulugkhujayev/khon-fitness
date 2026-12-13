#include <math.h>
#include <stdint.h>

static int lower_bound(const double *points, int count, double x) {
    int lo = 0, hi = count;
    while (lo < hi) {
        int mid = lo + (hi - lo) / 2;
        if (points[3*mid] < x) lo = mid + 1;
        else hi = mid;
    }
    return lo;
}

void occluded(int faces, const double *triangles, int count, const double *points, uint8_t *hidden) {
    for (int t = 0; t < faces; t++) {
        const double *a = triangles + 9*t, *b = a+3, *c = b+3;
        double left = fmin(a[0], fmin(b[0], c[0]));
        double right = fmax(a[0], fmax(b[0], c[0]));
        if (right < points[0] || left > points[3*(count-1)]) continue;
        double bottom = fmin(a[1], fmin(b[1], c[1]));
        double top = fmax(a[1], fmax(b[1], c[1]));
        double dx = b[0]-a[0], dy = b[1]-a[1], ex = c[0]-a[0], ey = c[1]-a[1];
        double area = dx*ey - dy*ex;
        if (fabs(area) < 1.e-14) continue;
        for (int i = lower_bound(points,count,left); i < count; i++) {
            const double *p = points + 3*i;
            if (p[0] > right) break;
            if (hidden[i] || p[1] < bottom || p[1] > top) continue;
            double x = p[0]-a[0], y = p[1]-a[1];
            double u = (x*ey-y*ex)/area, v = (dx*y-dy*x)/area;
            if (u<0 || v<0 || u+v>1) continue;
            if (a[2]+u*(b[2]-a[2])+v*(c[2]-a[2]) > p[2]+2.e-6) hidden[i] = 1;
        }
    }
}

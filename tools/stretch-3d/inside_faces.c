#include <math.h>
#include <stdint.h>
#include <stdlib.h>

void render(int size, int vertices, const double *screen, uint8_t *rgb) {
    double *depth = malloc((size_t)size * size * sizeof(*depth));
    if (!depth) abort();
    for (int i=0; i<size*size; ++i) depth[i]=-INFINITY;
    for (int i=0; i<vertices; i+=3) {
        const double *a=screen+3*i, *b=a+3, *c=b+3;
        double dx=b[0]-a[0], dy=b[1]-a[1], ex=c[0]-a[0], ey=c[1]-a[1];
        double area=dx*ey-dy*ex;
        if (fabs(area)<1e-10) continue;
        int xmin=fmax(0,floor(fmin(a[0],fmin(b[0],c[0]))));
        int xmax=fmin(size-1,ceil(fmax(a[0],fmax(b[0],c[0]))));
        int ymin=fmax(0,floor(fmin(a[1],fmin(b[1],c[1]))));
        int ymax=fmin(size-1,ceil(fmax(a[1],fmax(b[1],c[1]))));
        for (int y=ymin; y<=ymax; y++) for (int x=xmin; x<=xmax; x++) {
            double px=x+.5-a[0], py=y+.5-a[1];
            double u=(px*ey-py*ex)/area, v=(dx*py-dy*px)/area;
            if (u<0 || v<0 || u+v>1) continue;
            double z=a[2]+u*(b[2]-a[2])+v*(c[2]-a[2]);
            int idx=y*size+x;
            if (depth[idx]>=z) continue;
            depth[idx]=z;
            rgb[3*idx]=255;
            rgb[3*idx+1]=area>0 ? 255 : 0;
            rgb[3*idx+2]=255;
        }
    }
    free(depth);
}

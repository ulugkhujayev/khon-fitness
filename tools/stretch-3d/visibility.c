#include <math.h>
#include <stdlib.h>
#include <string.h>

typedef struct { double x, y, z; } Vector;
typedef struct { Vector right, up, eye; } View;
typedef struct { int a, b, c; } Triangle;

static double dot(Vector a, Vector b) {
    return a.x*b.x + a.y*b.y + a.z*b.z;
}

static double project(const Vector *points, int count, View view, Vector *screen, int size) {
    double left=INFINITY, bottom=INFINITY, right=-INFINITY, top=-INFINITY;
    for (int i=0; i<count; i++) {
        double x=dot(points[i], view.right), y=dot(points[i], view.up);
        screen[i]=(Vector){x, y, dot(points[i], view.eye)};
        left=fmin(x, left);
        bottom=fmin(y, bottom);
        right=fmax(x, right);
        top=fmax(y, top);
    }
    double scale=(size-4)/fmax(right-left, top-bottom);
    for (int i=0; i<count; i++) {
        screen[i].x=(screen[i].x-left)*scale+1.5;
        screen[i].y=(screen[i].y-bottom)*scale+1.5;
    }
    return scale;
}

static void rasterize(const Vector *screen, const Triangle *faces, int count, double *depth, int size) {
    for (int i=0; i<size*size; i++) depth[i]=-INFINITY;
    for (int i=0; i<count; i++) {
        Vector a=screen[faces[i].a], b=screen[faces[i].b], c=screen[faces[i].c];
        double dx=b.x-a.x, dy=b.y-a.y, ex=c.x-a.x, ey=c.y-a.y;
        double area=dx*ey-dy*ex;
        if (area<1.e-8) continue;
        double reciprocal=1./area;
        int x0=ceil(fmin(a.x,fmin(b.x,c.x))), x1=fmax(a.x,fmax(b.x,c.x));
        int y0=ceil(fmin(a.y,fmin(b.y,c.y))), y1=fmax(a.y,fmax(b.y,c.y));
        for (int y=y0; y<=y1; y++) {
            for (int x=x0; x<=x1; x++) {
                double u=((x-a.x)*ey-(y-a.y)*ex)*reciprocal;
                double v=((y-a.y)*dx-(x-a.x)*dy)*reciprocal;
                if (u<0 || v<0 || u+v>1) continue;
                double z=a.z+(b.z-a.z)*u+(c.z-a.z)*v;
                int index=y*size+x;
                depth[index]=fmax(z, depth[index]);
            }
        }
    }
}

int visibility(int size, int points, const Vector *positions, const Vector *normals,
               int triangles, const Triangle *faces, int samples, const View *directions,
               int ambient, double *cover) {
    Vector *screen=malloc((size_t)points*sizeof(*screen));
    double *depth=malloc((size_t)size*size*sizeof(*depth));
    double *total=calloc(points,sizeof(*total));
    if (!screen || !depth || !total) {
        free(screen);
        free(depth);
        free(total);
        return -1;
    }
    memset(cover,0,sizeof(*cover)*points);
    for (int ray=0; ray<samples; ray++) {
        View view=directions[ray];
        double scale=project(positions,points,view,screen,size);
        rasterize(screen,faces,triangles,depth,size);
        for (int i=0; i<points; i++) {
            double weight=dot(normals[i],view.eye);
            if (weight<=.04) continue;
            total[i]+=weight;
            Vector t=screen[i];
            int x=t.x+.5, y=t.y+.5;
            double span=depth[y*size+x]-t.z;
            double bias=(.85/scale)/weight+.001;
            if (span<=bias) continue;
            double shade=fmin(1.,(span-bias)/.008);
            if (ambient) shade*=.24+.76*exp(-span/.22);
            cover[i]+=weight*shade;
        }
    }
    for (int i=0; i<points; i++) cover[i]/=fmax(.06*samples,total[i]);
    free(screen);
    free(depth);
    free(total);
    return 0;
}

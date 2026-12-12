#include <math.h>
#include <stdint.h>
#include <stdlib.h>

typedef struct { double x, y, z; } Point;
typedef struct { int32_t index[3]; } Triangle;
typedef struct {
    Point low, high;
    int has_body;
} Bounds;
typedef struct {
    const Triangle *faces;
    const Point *vertices;
    Bounds *bounds;
    int count;
    int32_t *pair;
} Surface;

static Point subtract(Point a, Point b) {
    return (Point){a.x-b.x, a.y-b.y, a.z-b.z};
}

static Point cross(Point a, Point b) {
    return (Point){a.y*b.z-a.z*b.y, a.z*b.x-a.x*b.z, a.x*b.y-a.y*b.x};
}

static double dot(Point a, Point b) {
    return a.x*b.x + a.y*b.y + a.z*b.z;
}

static Point lower(Point a, Point b) {
    return (Point){fmin(a.x,b.x), fmin(a.y,b.y), fmin(a.z,b.z)};
}

static Point upper(Point a, Point b) {
    return (Point){fmax(a.x,b.x), fmax(a.y,b.y), fmax(a.z,b.z)};
}

static int pierces(const Point edge[3], const Point face[3]) {
    Point u = subtract(face[1],face[0]), v = subtract(face[2],face[0]);
    for (int i=0; i<3; ++i) {
        Point direction = subtract(edge[(i+1)%3],edge[i]);
        Point h = cross(direction,v);
        double determinant = dot(u,h);
        if (fabs(determinant)<1e-14) continue;
        Point s = subtract(edge[i],face[0]);
        double x = dot(s,h)/determinant;
        if (x<=0 || x>=1) continue;
        Point q = cross(s,u);
        double y = dot(direction,q)/determinant;
        if (y<=0 || x+y>=1) continue;
        double t = dot(v,q)/determinant;
        if (t>0.0001 && t<0.9999) return 1;
    }
    return 0;
}

static int intersects(const Surface *mesh, int i, int j) {
    Bounds a = mesh->bounds[i], b = mesh->bounds[j];
    if (!a.has_body && !b.has_body) return 0;
    if (a.high.x<b.low.x || a.high.y<b.low.y || a.high.z<b.low.z ||
        a.low.x>b.high.x || a.low.y>b.high.y || a.low.z>b.high.z) return 0;
    if (i==j) {
        if (i>=mesh->count) return 0;
        return intersects(mesh,2*i,2*i) || intersects(mesh,2*i,2*i+1) ||
               intersects(mesh,2*i+1,2*i+1);
    }
    if (i<mesh->count && i<j)
        return intersects(mesh,2*i,j) || intersects(mesh,2*i+1,j);
    if (j<mesh->count)
        return intersects(mesh,i,2*j) || intersects(mesh,i,2*j+1);

    Triangle f = mesh->faces[i-mesh->count], g = mesh->faces[j-mesh->count];
    Point p[3], q[3];
    for (int k=0; k<3; ++k) {
        for (int l=0; l<3; ++l)
            if (f.index[k]==g.index[l]) return 0;
        p[k]=mesh->vertices[f.index[k]];
        q[k]=mesh->vertices[g.index[k]];
    }
    if (!pierces(p,q) && !pierces(q,p)) return 0;
    mesh->pair[0]=i-mesh->count;
    mesh->pair[1]=j-mesh->count;
    return 1;
}

int first_crossing(int count, int head_start, const Triangle *faces,
                   const Point *vertices, int32_t *pair) {
    Bounds *bounds=calloc(2*count,sizeof(Bounds));
    if (bounds==NULL) return -1;
    for (int i=0; i<count; ++i) {
        const int32_t *triangle=faces[i].index;
        Point a=vertices[triangle[0]], b=vertices[triangle[1]], c=vertices[triangle[2]];
        bounds[i+count]=(Bounds){lower(lower(a,b),c),upper(upper(a,b),c),i<head_start};
    }
    for (int i=count-1; i>0; --i) {
        Bounds a=bounds[2*i], b=bounds[2*i+1];
        bounds[i]=(Bounds){lower(a.low,b.low),upper(a.high,b.high),a.has_body||b.has_body};
    }
    Surface mesh={faces,vertices,bounds,count,pair};
    int result=intersects(&mesh,1,1);
    free(bounds);
    return result;
}

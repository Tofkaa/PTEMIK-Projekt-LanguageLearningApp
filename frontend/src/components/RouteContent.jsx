import { Component, Suspense } from 'react';
import { useLocation } from 'react-router-dom';

class RouteErrorBoundary extends Component {
    state = { failed: false };

    static getDerivedStateFromError() {
        return { failed: true };
    }

    componentDidUpdate(previousProps) {
        if (this.state.failed && previousProps.pathname !== this.props.pathname) {
            this.setState({ failed: false });
        }
    }

    render() {
        if (this.state.failed) {
            return (
                <div className="container py-4">
                    <p role="alert">Az oldal betöltése sikertelen.</p>
                    <button type="button" className="btn btn-outline-secondary" onClick={() => window.location.reload()}>
                        Oldal újratöltése
                    </button>
                </div>
            );
        }

        return this.props.children;
    }
}

export default function RouteContent({ children }) {
    const { pathname } = useLocation();

    return (
        <RouteErrorBoundary pathname={pathname}>
            <Suspense fallback={<p className="container py-4" role="status">Oldal betöltése…</p>}>
                {children}
            </Suspense>
        </RouteErrorBoundary>
    );
}
